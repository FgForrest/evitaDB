/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.core.cdc;

import io.evitadb.api.requestResponse.cdc.CaptureArea;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.core.buffer.RingBuffer.OutsideScopeException;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.CDC;

/**
 * Tests for {@link ChangeCaptureRingBuffer} class.
 * Tests all cases of wraparound ring buffer behavior and verifies that the copyData methods
 * always return the correct count and order of items.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("Ring buffer should")
@Tag(ENGINE)
@Tag(CDC)
class ChangeCaptureRingBufferTest {

    public static final BiConsumer<Integer, ChangeCatalogCapture> DEFAULT_ASSERTIONS = (i, capture) -> {
        assertEquals(1L, capture.version());
        assertEquals(i, capture.index());
        assertEquals("entity" + i, capture.entityType());
    };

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
				() -> new ChangeCaptureRingBuffer<>(null, 1L, 0, 10L, 1, ChangeCatalogCapture.class)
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
				() -> new ChangeCaptureRingBuffer<>(null, 1L, 0, 10L, 2, ChangeCatalogCapture.class)
			);
		}
	}

    /**
     * Tests a half-empty buffer scenario where the buffer is not yet full.
     */
    @Test
    @DisplayName("handle half-empty buffer scenario")
    void shouldHandleHalfEmptyBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
            null, 1L, 0, 10L, 5,
            ChangeCatalogCapture.class
        );

        // Add 3 captures to the buffer (less than capacity)
        final ChangeCatalogCapture capture1 = createCapture(1L, 0, "entity1");
        final ChangeCatalogCapture capture2 = createCapture(1L, 1, "entity1");
        final ChangeCatalogCapture capture3 = createCapture(1L, 2, "entity2");

        buffer.offer(capture1);
        buffer.offer(capture2);
        buffer.offer(capture3);

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Copy data from the buffer starting from version 1, index 0
        final List<ChangeCatalogCapture> captureList = List.of(capture1, capture2, capture3);
        verifyCopyToOperationWithList(buffer, 1L, 0, 3, captureList);
    }

    /**
     * Tests a buffer that wraps but is not yet full.
     */
    @Test
    @DisplayName("handle wrapping but not full buffer scenario")
    void shouldHandleWrappingButNotFullBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
            null, 1L, 0, 10L, 5,
            ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(1L, i, "entity" + i));
        }

        // Verify buffer state - the first two items should be removed
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(2, buffer.getEffectiveStartIndex()); // second index (we're indexing from zero)

        // Copy data from the buffer starting from version 1, index 2
        verifyCopyToOperation(buffer, 1L, 2, 5, DEFAULT_ASSERTIONS, 2, 7);

        // Copy data from the buffer starting from version 1, index 4
        verifyCopyToOperation(buffer, 1L, 4, 3, DEFAULT_ASSERTIONS, 4, 7);

	    // Try to copy from an index that's no longer in the buffer
        try {
            buffer.copyTo(new WalPointer(1L, 0), new ArrayDeque<>());
            fail("Should throw OutsideScopeException");
        } catch (OutsideScopeException e) {
            // Expected exception
        }
    }

    /**
     * Tests a buffer that wraps and is completely full.
     */
    @Test
    @DisplayName("handle wrapping and full buffer scenario")
    void shouldHandleWrappingAndFullBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add exactly 5 captures to fill the buffer
        for (int i = 0; i < 5; i++) {
            buffer.offer(createCapture(1L, i, "entity" + i));
        }

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Add one more capture to cause the buffer to wrap and remove the oldest item
        buffer.offer(createCapture(1L, 5, "entity5"));

        // Verify buffer state - the first item should be removed
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(1, buffer.getEffectiveStartIndex());

        // Copy data from the buffer starting from version 1, index 1
        verifyCopyToOperation(buffer, 1L, 1, 5, DEFAULT_ASSERTIONS, 1, 6);
    }

    /**
     * Tests the copyTo method to verify it returns the correct count and order of items.
     */
    @Test
    @DisplayName("copy data with correct count and order")
    void shouldCopyDataWithCorrectCountAndOrder() {
        // Create a buffer with size 10
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 10,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions and indexes
        buffer.offer(createCapture(1L, 0, "entity1"));
        buffer.offer(createCapture(1L, 1, "entity1"));
        buffer.offer(createCapture(2L, 0, "entity2"));
        buffer.offer(createCapture(2L, 1, "entity2"));
        buffer.offer(createCapture(3L, 0, "entity3"));

        // Copy data from version 1, index 1
        final List<ChangeCatalogCapture> expectedCaptures1 = new ArrayList<>();
        expectedCaptures1.add(createCapture(1L, 1, "entity1"));
        expectedCaptures1.add(createCapture(2L, 0, "entity2"));
        expectedCaptures1.add(createCapture(2L, 1, "entity2"));
        expectedCaptures1.add(createCapture(3L, 0, "entity3"));
        verifyCopyToOperationWithList(buffer, 1L, 1, 4, expectedCaptures1);

        // Copy data from version 2, index 0
        final List<ChangeCatalogCapture> expectedCaptures2 = new ArrayList<>();
        expectedCaptures2.add(createCapture(2L, 0, "entity2"));
        expectedCaptures2.add(createCapture(2L, 1, "entity2"));
        expectedCaptures2.add(createCapture(3L, 0, "entity3"));
        verifyCopyToOperationWithList(buffer, 2L, 0, 3, expectedCaptures2);
    }

	/**
	 * Verifies that `copyTo` reports the capture it copied last when the copy ends in the last slot of the array.
	 */
	@Test
	@DisplayName("return the last copied capture when the copy ends in the last array slot")
	void shouldReturnLastCopiedCaptureWhenCopyEndsInLastArraySlot() throws OutsideScopeException {
		// given a two-slot buffer filled exactly up to the end of its array
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 2, ChangeCatalogCapture.class
		);
		final ChangeCatalogCapture firstCapture = createCapture(1L, 0, "entity0");
		final ChangeCatalogCapture lastCapture = createCapture(1L, 1, "entity1");
		buffer.offer(firstCapture);
		buffer.offer(lastCapture);

		// when copying both captures, and then only the one in the last slot
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		final Optional<ChangeCatalogCapture> lastOfBoth = buffer.copyTo(new WalPointer(1L, 0), copied);
		final Optional<ChangeCatalogCapture> lastOfOne = buffer.copyTo(new WalPointer(1L, 1), new ArrayDeque<>());

		// then both copies report the capture in the last slot - the publisher moves a subscriber whose queue the
		// copy filled to the version of the capture reported here
		assertEquals(List.of(firstCapture, lastCapture), List.copyOf(copied));
		assertAll(
			() -> assertEquals(Optional.of(lastCapture), lastOfBoth, "copy of both captures"),
			() -> assertEquals(Optional.of(lastCapture), lastOfOne, "copy of the last-slot capture alone")
		);
	}

	/**
	 * Verifies that a copy of a wrapped buffer reports the last tail capture when its head segment copies nothing.
	 */
	@Test
	@DisplayName("return the last tail capture when the head of a wrapped buffer copies nothing")
	void shouldReturnTailCaptureWhenWrappedCopyHeadCopiesNothing() throws OutsideScopeException {
		// given a three-slot buffer that wrapped: version 4 overwrote version 1 at the start of the array, so the tail
		// segment (end of the array) holds versions 2 and 3 and the head segment (start of the array) version 4,
		// which lies above the effective last version 3
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 3L, 3, ChangeCatalogCapture.class
		);
		buffer.offer(createCapture(1L, 0, "entity0"));
		final ChangeCatalogCapture firstTailCapture = createCapture(2L, 0, "entity1");
		final ChangeCatalogCapture lastTailCapture = createCapture(3L, 0, "entity2");
		buffer.offer(firstTailCapture);
		buffer.offer(lastTailCapture);
		buffer.offer(createCapture(4L, 0, "entity3"));

		// when copying from version 2 - the tail copy runs to the array end, the head copy stops at version 4
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		final Optional<ChangeCatalogCapture> lastCopied = buffer.copyTo(new WalPointer(2L, 0), copied);

		// then the copy reports the last tail capture - the newest one it delivered
		assertEquals(List.of(firstTailCapture, lastTailCapture), List.copyOf(copied));
		assertEquals(Optional.of(lastTailCapture), lastCopied);
	}

    /**
     * Tests the effectiveLastCatalogVersion property to ensure it limits the items returned.
     */
    @Test
    @DisplayName("respect effective last catalog version")
    void shouldRespectEffectiveLastCatalogVersion() {
        // Create a buffer with size 10 and effectiveLastCatalogVersion of 2
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 2L, 10,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions
        buffer.offer(createCapture(1L, 0, "entity1"));
        buffer.offer(createCapture(1L, 1, "entity1"));
        buffer.offer(createCapture(2L, 0, "entity2"));
        buffer.offer(createCapture(2L, 1, "entity2"));
        buffer.offer(createCapture(3L, 0, "entity3")); // This should not be returned due to effectiveLastCatalogVersion

        // Copy data from version 1, index 0
        verifyCopyToOperation(buffer, 1L, 0, 4, (i, capture) -> {
            if (i < 2) {
                assertEquals(1L, capture.version());
            } else {
                assertEquals(2L, capture.version());
                i -= 2;
            }
            assertEquals(i, capture.index());
        }, 0, 4);

        // Update effectiveLastCatalogVersion to include version 3
        buffer.setEffectiveLastCatalogVersion(3L);

        // Copy data again and verify it returns 5 items now
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(1L, 0), result);
            assertEquals(5, result.size()); // Now should return all 5 items
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests a half-empty buffer scenario using forEachSince.
     */
    @Test
    @DisplayName("handle half-empty buffer scenario with forEachSince")
    void shouldHandleHalfEmptyBufferWithForEachSince() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
            null, 1L, 0, 10L, 5,
            ChangeCatalogCapture.class
        );

        // Add 3 captures to the buffer (less than capacity)
        final ChangeCatalogCapture capture1 = createCapture(1L, 0, "entity1");
        final ChangeCatalogCapture capture2 = createCapture(1L, 1, "entity1");
        final ChangeCatalogCapture capture3 = createCapture(1L, 2, "entity2");

        buffer.offer(capture1);
        buffer.offer(capture2);
        buffer.offer(capture3);

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Iterate over data from the buffer starting from version 1, index 0
        final List<ChangeCatalogCapture> captureList = List.of(capture1, capture2, capture3);
        verifyForEachSinceOperationWithList(buffer, 1L, 0, 3, captureList);
    }

    /**
     * Tests a buffer that wraps but is not yet full using forEachSince.
     */
    @Test
    @DisplayName("handle wrapping but not full buffer scenario with forEachSince")
    void shouldHandleWrappingButNotFullBufferWithForEachSince() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
            null, 1L, 0, 10L, 5,
            ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(1L, i, "entity" + i));
        }

        // Verify buffer state - the first two items should be removed
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(2, buffer.getEffectiveStartIndex()); // second index (we're indexing from zero)

        // Iterate over data from the buffer starting from version 1, index 2
        verifyForEachSinceOperation(buffer, 1L, 2, 5, DEFAULT_ASSERTIONS, 2, 7);

        // Iterate over data from the buffer starting from version 1, index 4
        verifyForEachSinceOperation(buffer, 1L, 4, 3, DEFAULT_ASSERTIONS, 4, 7);

        // Try to iterate from an index that's no longer in the buffer
        try {
            buffer.forEachSince(new WalPointer(1L, 0), capture -> {});
            fail("Should throw OutsideScopeException");
        } catch (OutsideScopeException e) {
            // Expected exception
        }
    }

    /**
     * Tests a buffer that wraps and is completely full using forEachSince.
     */
    @Test
    @DisplayName("handle wrapping and full buffer scenario with forEachSince")
    void shouldHandleWrappingAndFullBufferWithForEachSince() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add exactly 5 captures to fill the buffer
        for (int i = 0; i < 5; i++) {
            buffer.offer(createCapture(1L, i, "entity" + i));
        }

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Add one more capture to cause the buffer to wrap and remove the oldest item
        buffer.offer(createCapture(1L, 5, "entity5"));

        // Verify buffer state - the first item should be removed
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(1, buffer.getEffectiveStartIndex());

        // Iterate over data from the buffer starting from version 1, index 1
        verifyForEachSinceOperation(buffer, 1L, 1, 5, DEFAULT_ASSERTIONS, 1, 6);
    }

    /**
     * Tests the forEachSince method to verify it returns the correct count and order of items.
     */
    @Test
    @DisplayName("iterate over data with correct count and order with forEachSince")
    void shouldIterateOverDataWithCorrectCountAndOrderWithForEachSince() {
        // Create a buffer with size 10
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 10,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions and indexes
        buffer.offer(createCapture(1L, 0, "entity1"));
        buffer.offer(createCapture(1L, 1, "entity1"));
        buffer.offer(createCapture(2L, 0, "entity2"));
        buffer.offer(createCapture(2L, 1, "entity2"));
        buffer.offer(createCapture(3L, 0, "entity3"));

        // Iterate over data from version 1, index 1
        final List<ChangeCatalogCapture> expectedCaptures1 = new ArrayList<>();
        expectedCaptures1.add(createCapture(1L, 1, "entity1"));
        expectedCaptures1.add(createCapture(2L, 0, "entity2"));
        expectedCaptures1.add(createCapture(2L, 1, "entity2"));
        expectedCaptures1.add(createCapture(3L, 0, "entity3"));
        verifyForEachSinceOperationWithList(buffer, 1L, 1, 4, expectedCaptures1);

        // Iterate over data from version 2, index 0
        final List<ChangeCatalogCapture> expectedCaptures2 = new ArrayList<>();
        expectedCaptures2.add(createCapture(2L, 0, "entity2"));
        expectedCaptures2.add(createCapture(2L, 1, "entity2"));
        expectedCaptures2.add(createCapture(3L, 0, "entity3"));
        verifyForEachSinceOperationWithList(buffer, 2L, 0, 3, expectedCaptures2);
    }

    /**
     * Tests the effectiveLastCatalogVersion property to ensure it limits the items returned by forEachSince.
     */
    @Test
    @DisplayName("respect effective last catalog version with forEachSince")
    void shouldRespectEffectiveLastCatalogVersionWithForEachSince() {
        // Create a buffer with size 10 and effectiveLastCatalogVersion of 2
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 2L, 10,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions
        buffer.offer(createCapture(1L, 0, "entity1"));
        buffer.offer(createCapture(1L, 1, "entity1"));
        buffer.offer(createCapture(2L, 0, "entity2"));
        buffer.offer(createCapture(2L, 1, "entity2"));
        buffer.offer(createCapture(3L, 0, "entity3")); // This should not be returned due to effectiveLastCatalogVersion

        // Iterate over data from version 1, index 0
        verifyForEachSinceOperation(buffer, 1L, 0, 4, (i, capture) -> {
            if (i < 2) {
                assertEquals(1L, capture.version());
            } else {
                assertEquals(2L, capture.version());
                i -= 2;
            }
            assertEquals(i, capture.index());
        }, 0, 4);

        // Update effectiveLastCatalogVersion to include version 3
        buffer.setEffectiveLastCatalogVersion(3L);

        // Iterate over data again and verify it returns 5 items now
        final AtomicInteger count = new AtomicInteger(0);
        try {
            buffer.forEachSince(new WalPointer(1L, 0), capture -> count.incrementAndGet());
            assertEquals(5, count.get()); // Now should return all 5 items
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Identity of the catalog incarnation the captures of the tests belong to - the ring buffer does not interpret it.
     */
    private static final UUID CATALOG_ID = UUID.fromString("4b3f2c1d-8e7a-4f6b-9c5d-2a1e0f9b8c7d");

    /**
     * Helper method to create a ChangeCatalogCapture instance.
     */
	@Nonnull
    private static ChangeCatalogCapture createCapture(long version, int index, String entityType) {
        return new ChangeCatalogCapture(
            CATALOG_ID,
            version,
            index,
            OffsetDateTime.now(),
            CaptureArea.DATA,
            entityType,
            null,
            Operation.UPSERT,
            null
        );
    }

    /**
     * Helper method to verify the buffer copy operation with expected captures.
     *
     * @param buffer           the buffer to copy from
     * @param version          the version to start copying from
     * @param index            the index to start copying from
     * @param expectedSize     the expected number of items to be copied
     * @param expectedCaptures the list of expected captures
     */
    private static void verifyCopyToOperationWithList(
        @Nonnull ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer,
        long version,
        int index,
        int expectedSize,
        @Nonnull List<ChangeCatalogCapture> expectedCaptures
    ) {
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(version, index), result);
            assertEquals(expectedSize, result.size());

            // Verify the order of items
            for (ChangeCatalogCapture expectedCapture : expectedCaptures) {
                assertEquals(expectedCapture, result.poll());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Helper method to verify the buffer copy operation with validation function.
     *
     * @param buffer         the buffer to copy from
     * @param version        the version to start copying from
     * @param index          the index to start copying from
     * @param expectedSize   the expected number of items to be copied
     * @param validator      the BiConsumer to validate each capture against its index
     * @param startIndex     the start index for validation
     * @param endIndexExcl   the end index (exclusive) for validation
     */
    /**
     * Generates a stream of 20 random seeds for fuzzy testing.
     */
    @Nonnull
    static Stream<Arguments> generateRandomSeeds() {
        final Random random = new Random();
        return IntStream.generate(() -> random.nextInt(1000))
            .distinct()
            .limit(20)
            .mapToObj(Arguments::of);
    }

    /**
     * Helper method to verify the buffer copy operation.
     *
     * @param buffer     the buffer to copy from (must not be null)
     * @param version    the version to start copying from
     * @param index      the index to start copying from
     * @param expectedSize the expected number of items to be copied
     * @param validator  callback to validate each captured change (must not be null)
     * @param startIndex start index (inclusive) in expected sequence
     * @param endIndexExcl end index (exclusive) in expected sequence
     */
    private static void verifyCopyToOperation(
        @Nonnull ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer,
        long version,
        int index,
        int expectedSize,
        @Nonnull BiConsumer<Integer, ChangeCatalogCapture> validator,
        int startIndex,
        int endIndexExcl
    ) {
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(version, index), result);
            assertEquals(expectedSize, result.size());

            // Verify the order of items
            for (int i = startIndex; i < endIndexExcl; i++) {
                ChangeCatalogCapture capture = result.poll();
                validator.accept(i, capture);
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Helper method to verify the buffer forEachSince operation with expected captures.
     *
     * @param buffer           the buffer to iterate over
     * @param version          the version to start iterating from
     * @param index            the index to start iterating from
     * @param expectedSize     the expected number of items to be iterated
     * @param expectedCaptures the list of expected captures
     */
    private static void verifyForEachSinceOperationWithList(
        @Nonnull ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer,
        long version,
        int index,
        int expectedSize,
        @Nonnull List<ChangeCatalogCapture> expectedCaptures
    ) {
        final List<ChangeCatalogCapture> result = new ArrayList<>();
        try {
            buffer.forEachSince(new WalPointer(version, index), result::add);
            assertEquals(expectedSize, result.size());

            // Verify the order of items
            for (int i = 0; i < expectedCaptures.size(); i++) {
                assertEquals(expectedCaptures.get(i), result.get(i));
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Helper method to verify the buffer forEachSince operation.
     *
     * @param buffer     the buffer to iterate over (must not be null)
     * @param version    the version to start iterating from
     * @param index      the index to start iterating from
     * @param expectedSize the expected number of items to be iterated
     * @param validator  callback to validate each captured change (must not be null)
     * @param startIndex start index (inclusive) in expected sequence
     * @param endIndexExcl end index (exclusive) in expected sequence
     */
    private static void verifyForEachSinceOperation(
        @Nonnull ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer,
        long version,
        int index,
        int expectedSize,
        @Nonnull BiConsumer<Integer, ChangeCatalogCapture> validator,
        int startIndex,
        int endIndexExcl
    ) {
        final List<ChangeCatalogCapture> result = new ArrayList<>();
        try {
            buffer.forEachSince(new WalPointer(version, index), result::add);
            assertEquals(expectedSize, result.size());

            // Verify the order of items
            for (int i = startIndex; i < endIndexExcl; i++) {
                ChangeCatalogCapture capture = result.get(i - startIndex);
                validator.accept(i, capture);
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }
    /**
     * Tests the clearAllUntil method on an empty buffer.
     * Verifies that calling clearAllUntil on an empty buffer doesn't cause any issues.
     */
    @Test
    @DisplayName("handle clearAllUntil on empty buffer")
    void shouldHandleClearAllUntilOnEmptyBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Call clearAllUntil on the empty buffer
        buffer.clearAllUntil(2L);

        // Verify buffer state
        assertEquals(2L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Add a capture and verify it's still accessible
        final ChangeCatalogCapture capture = createCapture(3L, 0, "entity0");
        buffer.offer(capture);

        // Copy data from the buffer and verify
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(2L, 0), result);
            assertEquals(1, result.size());
            assertEquals(capture, result.poll());
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllUntil method on a partially filled buffer.
     * Verifies that items with versions less than the specified version are cleared.
     */
    @Test
    @DisplayName("handle clearAllUntil on partially filled buffer")
    void shouldHandleClearAllUntilOnPartiallyFilledBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions
        buffer.offer(createCapture(1L, 0, "entity0"));
        buffer.offer(createCapture(2L, 0, "entity1"));
        buffer.offer(createCapture(3L, 0, "entity2"));

        // Clear all entries up to version 2
        buffer.clearAllUntil(2L);

        // Verify buffer state
        assertEquals(2L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Copy data from the buffer and verify only version 3 remains
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(2L, 0), result);
            assertEquals(2, result.size());
            final ChangeCatalogCapture capture1 = result.poll();
            assertEquals(2L, capture1.version());
            assertEquals(0, capture1.index());
            assertEquals("entity1", capture1.entityType());

            final ChangeCatalogCapture capture2 = result.poll();
            assertEquals(3L, capture2.version());
            assertEquals(0, capture2.index());
            assertEquals("entity2", capture2.entityType());
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }

        // Try to access data before the cleared version
        try {
            buffer.copyTo(new WalPointer(0L, 0), new ArrayDeque<>());
            fail("Should throw OutsideScopeException");
        } catch (OutsideScopeException e) {
            // Expected exception
        }
    }

    /**
     * Tests the clearAllUntil method on a full buffer.
     * Verifies that items with versions less than the specified version are cleared.
     */
    @Test
    @DisplayName("handle clearAllUntil on full buffer")
    void shouldHandleClearAllUntilOnFullBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add exactly 5 captures to fill the buffer
        for (int i = 0; i < 5; i++) {
            buffer.offer(createCapture(i + 1L, 0, "entity" + i));
        }

        // Clear all entries up to version 3
        buffer.clearAllUntil(3L);

        // Verify buffer state
        assertEquals(3L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Copy data from the buffer and verify only versions 3, 4, and 5 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(3L, 0), result);
            assertEquals(3, result.size());

            // Verify the remaining captures
            for (int i = 0; i < 3; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 3L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 2), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllUntil method on a wrapped around buffer.
     * Verifies that items with versions less than the specified version are cleared
     * correctly when the buffer has wrapped around.
     */
    @Test
    @DisplayName("handle clearAllUntil on wrapped around buffer")
    void shouldHandleClearAllUntilOnWrappedAroundBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(i + 1L, 0, "entity" + i));
        }

        // Verify buffer has wrapped around
        assertEquals(3, buffer.getEffectiveStartCatalogVersion());

        // Clear all entries up to version 4
        buffer.clearAllUntil(4L);

        // Verify buffer state
        assertEquals(4L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Copy data from the buffer and verify only versions 4, 5, 6, and 7 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(4L, 0), result);
            assertEquals(4, result.size());

            // Verify the remaining captures
            for (int i = 0; i < 4; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 4L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 3), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

	/**
	 * Verifies that releasing the whole wrapped tail keeps the head captures the buffer still claims to cover.
	 */
	@Test
	@DisplayName("keep head captures when clearAllUntil releases the whole wrapped tail")
	void shouldKeepHeadCapturesWhenClearAllUntilReleasesWholeWrappedTail() throws OutsideScopeException {
		// given a two-slot buffer that wrapped: version 3 overwrote version 1 at the start of the array, so the tail
		// segment (end of the array) holds version 2 and the head segment (start of the array) version 3
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 2, ChangeCatalogCapture.class
		);
		buffer.offer(createCapture(1L, 0, "entity0"));
		buffer.offer(createCapture(2L, 0, "entity1"));
		final ChangeCatalogCapture headCapture = createCapture(3L, 0, "entity2");
		buffer.offer(headCapture);

		// when releasing every capture below version 3 - the whole tail segment and nothing of the head
		buffer.clearAllUntil(3L);

		// then a copy from version 3 lies inside the covered range, so it never turns to the WAL and must still
		// deliver the head capture
		assertEquals(3L, buffer.getEffectiveStartCatalogVersion());
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		buffer.copyTo(new WalPointer(3L, 0), copied);
		assertEquals(List.of(headCapture), List.copyOf(copied));
	}

	/**
	 * Verifies that a release ending inside the head of a wrapped buffer drops, after the whole tail, the head
	 * captures below the boundary as well.
	 */
	@Test
	@DisplayName("drop head captures below the boundary when clearAllUntil ends inside the wrapped head")
	void shouldDropHeadCapturesBelowBoundaryWhenClearAllUntilEndsInsideWrappedHead() throws OutsideScopeException {
		// given a three-slot buffer that wrapped: versions 4 and 5 overwrote versions 1 and 2 at the start of the array,
		// so the tail segment (end of the array) holds version 3 and the head segment versions 4 and 5
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 3, ChangeCatalogCapture.class
		);
		for (int i = 0; i < 4; i++) {
			buffer.offer(createCapture(i + 1L, 0, "entity" + i));
		}
		final ChangeCatalogCapture retainedCapture = createCapture(5L, 0, "entity4");
		buffer.offer(retainedCapture);

		// when releasing every capture below version 5 - the whole tail segment and the first head capture
		buffer.clearAllUntil(5L);

		// then the buffer covers version 5 onwards and holds exactly its capture
		assertEquals(5L, buffer.getEffectiveStartCatalogVersion());
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		buffer.copyTo(new WalPointer(5L, 0), copied);
		assertEquals(List.of(retainedCapture), List.copyOf(copied));
	}

	/**
	 * Verifies that a release above every capture empties a wrapped buffer whose data ends at the end of its array,
	 * and that the emptied buffer takes new captures again.
	 */
	@Test
	@DisplayName("empty a wrapped buffer and take new captures when clearAllUntil exceeds every capture")
	void shouldEmptyWrappedBufferWhenClearAllUntilExceedsEveryCapture() throws OutsideScopeException {
		// given a two-slot buffer that wrapped all the way round: versions 3 and 4 overwrote versions 1 and 2, so its
		// data starts at the start of the array and ends at the end of it
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 2, ChangeCatalogCapture.class
		);
		for (int i = 0; i < 4; i++) {
			buffer.offer(createCapture(i + 1L, 0, "entity" + i));
		}

		// when releasing every capture below version 5 - all of them
		buffer.clearAllUntil(5L);

		// then the buffer covers version 5 onwards and holds nothing - its end moved back to its start, so the
		// emptied slots are not read as captures ...
		assertEquals(5L, buffer.getEffectiveStartCatalogVersion());
		final Queue<ChangeCatalogCapture> copiedFromEmpty = new ArrayDeque<>();
		assertEquals(Optional.empty(), buffer.copyTo(new WalPointer(5L, 0), copiedFromEmpty));
		assertTrue(copiedFromEmpty.isEmpty());

		// ... and a capture offered afterwards is copied from it again
		final ChangeCatalogCapture newCapture = createCapture(5L, 0, "entity4");
		buffer.offer(newCapture);
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		assertEquals(Optional.of(newCapture), buffer.copyTo(new WalPointer(5L, 0), copied));
		assertEquals(List.of(newCapture), List.copyOf(copied));
	}

	/**
	 * Verifies that after a full clear a copy from the newest discarded capture, or from before it, is refused also
	 * once new captures were offered, while a copy from the position right after it is served from the buffer.
	 */
	@Test
	@DisplayName("refuse a copy from a capture clearAll discarded and serve the captures offered afterwards")
	void shouldRefuseCopyFromDiscardedCaptureWhenBufferWasCleared() throws OutsideScopeException {
		// given a buffer holding two captures of version 1 and one of version 2
		final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5, ChangeCatalogCapture.class
		);
		buffer.offer(createCapture(1L, 0, "entity0"));
		buffer.offer(createCapture(1L, 1, "entity1"));
		buffer.offer(createCapture(2L, 0, "entity2"));

		// when clearing everything and then offering a capture of version 3
		buffer.clearAll();
		final ChangeCatalogCapture newCapture = createCapture(3L, 0, "entity3");
		buffer.offer(newCapture);

		// then the newest discarded capture is the start of the buffer, which a copy from it or from before it must
		// read from another source ...
		assertEquals(2L, buffer.getEffectiveStartCatalogVersion());
		assertEquals(0, buffer.getEffectiveStartIndex());
		assertThrows(OutsideScopeException.class, () -> buffer.copyTo(new WalPointer(2L, 0), new ArrayDeque<>()));
		assertThrows(OutsideScopeException.class, () -> buffer.copyTo(new WalPointer(1L, 1), new ArrayDeque<>()));

		// ... while a copy from the position right after it delivers the capture offered after the clear
		final Queue<ChangeCatalogCapture> copied = new ArrayDeque<>();
		assertEquals(Optional.of(newCapture), buffer.copyTo(new WalPointer(2L, 1), copied));
		assertEquals(List.of(newCapture), List.copyOf(copied));
	}

    /**
     * Tests the clearAllAfter method on an empty buffer.
     * Verifies that calling clearAllAfter on an empty buffer doesn't cause any issues.
     */
    @Test
    @DisplayName("handle clearAllAfter on empty buffer")
    void shouldHandleClearAllAfterOnEmptyBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Call clearAllAfter on the empty buffer
        buffer.clearAllAfter(2L);

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Add a capture and verify it's still accessible
        final ChangeCatalogCapture capture = createCapture(2L, 0, "entity0");
        buffer.offer(capture);

        // Copy data from the buffer and verify
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(1L, 0), result);
            assertEquals(1, result.size());
            assertEquals(capture, result.poll());
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllAfter method on a partially filled buffer.
     * Verifies that items with versions greater than the specified version are cleared.
     */
    @Test
    @DisplayName("handle clearAllAfter on partially filled buffer")
    void shouldHandleClearAllAfterOnPartiallyFilledBuffer() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add captures with different versions
        buffer.offer(createCapture(1L, 0, "entity0"));
        buffer.offer(createCapture(2L, 0, "entity1"));
        buffer.offer(createCapture(3L, 0, "entity2"));

        // Clear all entries after version 2
        buffer.clearAllAfter(2L);

        // Verify buffer state
        assertEquals(1L, buffer.getEffectiveStartCatalogVersion());
        assertEquals(0, buffer.getEffectiveStartIndex());

        // Copy data from the buffer and verify only versions 1 and 2 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(1L, 0), result);
            assertEquals(2, result.size());

            final ChangeCatalogCapture capture1 = result.poll();
            assertEquals(1L, capture1.version());
            assertEquals(0, capture1.index());
            assertEquals("entity0", capture1.entityType());

            final ChangeCatalogCapture capture2 = result.poll();
            assertEquals(2L, capture2.version());
            assertEquals(0, capture2.index());
            assertEquals("entity1", capture2.entityType());
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllAfter method on a full buffer that has wrapped around.
     * Verifies that items with versions greater than the specified version are cleared
     * correctly when the buffer has wrapped around.
     */
    @Test
    @DisplayName("handle clearAllAfter on wrapped around buffer at the boundary")
    void shouldHandleClearAllAfterOnWrappedAroundBufferAtTheBoundary() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(i + 1L, 0, "entity" + i));
        }

        // Verify buffer has wrapped around
        assertEquals(3, buffer.getEffectiveStartCatalogVersion());

        // Clear all entries after version 5
        buffer.clearAllAfter(5L);

        // Copy data from the buffer and verify only versions 3, 4, and 5 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(3L, 0), result);
            assertEquals(3, result.size());

            // Verify the remaining captures
            for (int i = 0; i < 3; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 3L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 2), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllAfter method on a full buffer that has wrapped around.
     * Verifies that items with versions greater than the specified version are cleared
     * correctly when the buffer has wrapped around.
     */
    @Test
    @DisplayName("handle clearAllAfter on wrapped around buffer at tail")
    void shouldHandleClearAllAfterOnWrappedAroundBufferAtTail() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(i + 1L, 0, "entity" + i));
        }

        // Verify buffer has wrapped around
        assertEquals(3, buffer.getEffectiveStartCatalogVersion());

        // Clear all entries after version 4
        buffer.clearAllAfter(4L);

        // Copy data from the buffer and verify only versions 3, 4, and 5 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(3L, 0), result);
            assertEquals(2, result.size());

            // Verify the remaining captures
            for (int i = 0; i < 2; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 3L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 2), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests the clearAllAfter method on a full buffer that has wrapped around.
     * Verifies that items with versions greater than the specified version are cleared
     * correctly when the buffer has wrapped around.
     */
    @Test
    @DisplayName("handle clearAllAfter on wrapped around buffer at head")
    void shouldHandleClearAllAfterOnWrappedAroundBufferAtHead() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add 7 captures to the buffer (more than capacity, causing wrap)
        for (int i = 0; i < 7; i++) {
            buffer.offer(createCapture(i + 1L, 0, "entity" + i));
        }

        // Verify buffer has wrapped around
        assertEquals(3, buffer.getEffectiveStartCatalogVersion());

        // Clear all entries after version 5
        buffer.clearAllAfter(6L);

        // Copy data from the buffer and verify only versions 3, 4, and 5 remain
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(3L, 0), result);
            assertEquals(4, result.size());

            // Verify the remaining captures
            for (int i = 0; i < 4; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 3L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 2), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Tests clearAllAfter on a wrapped-around buffer when the boundary falls in a gap between two retained
     * versions (version 7 is absent). Because the buffer has wrapped, the clear runs over two segments; the
     * boundary must still resolve to its insertion point in whichever segment contains the gap, removing
     * only the entries strictly above it (version 8) while every retained version below it survives. This is
     * the wrapped-around counterpart of the interior-gap regression guarded for the non-wrapped buffer.
     */
    @Test
    @DisplayName("handle clearAllAfter on wrapped around buffer with the boundary in a gap")
    void shouldHandleClearAllAfterOnWrappedAroundBufferWithBoundaryInGap() {
        // Create a buffer with size 5
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, 5,
			ChangeCatalogCapture.class
        );

        // Add 7 captures with a gap at version 7 (versions 1,2,3,4,5,6,8), overflowing the capacity-5
        // buffer so it wraps and retains only the last five offered versions: 3,4,5,6,8
        final long[] versions = {1L, 2L, 3L, 4L, 5L, 6L, 8L};
        for (int i = 0; i < versions.length; i++) {
            buffer.offer(createCapture(versions[i], 0, "entity" + i));
        }

        // Verify buffer has wrapped around and retained version 3 as the oldest
        assertEquals(3, buffer.getEffectiveStartCatalogVersion());

        // Clear all entries at or after the absent boundary version 7 — only version 8 sits above it
        buffer.clearAllAfter(7L);

        // Copy data and verify versions 3, 4, 5 and 6 remain (version 8 removed, nothing below 7 touched)
        final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();
        try {
            buffer.copyTo(new WalPointer(3L, 0), result);
            assertEquals(4, result.size());

            for (int i = 0; i < 4; i++) {
                final ChangeCatalogCapture capture = result.poll();
                assertEquals(i + 3L, capture.version());
                assertEquals(0, capture.index());
                assertEquals("entity" + (i + 2), capture.entityType());
            }
        } catch (OutsideScopeException e) {
            fail("Should not throw OutsideScopeException");
        }
    }

    /**
     * Fuzzy test for the ring buffer that tests different types of rotations and copy-to operations.
     * For each seed, it creates a random number of captures and adds them to the buffer, then performs
     * random copy-to operations and verifies the results against a control ArrayList.
     *
     * @param seed the random seed to use for the test
     */
    @ParameterizedTest
    @MethodSource("generateRandomSeeds")
    @DisplayName("handle random operations in fuzzy test")
    void shouldHandleRandomOperationsInFuzzyTest(int seed) {
        // Create a random number generator with the given seed
        final Random random = new Random(seed);

        // Create a buffer with a random size between 5 and 20
        final int bufferSize = random.nextInt(16) + 5;
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, bufferSize,
			ChangeCatalogCapture.class
        );

        // Create a control ArrayList to verify the results
        final ArrayList<ChangeCatalogCapture> controlList = new ArrayList<>();

        // Add a random number of captures to the buffer (between 10 and 50)
        final int captureCount = random.nextInt(41) + 10;
        for (int i = 0; i < captureCount; i++) {
            final ChangeCatalogCapture capture = createCapture(1L, i, "entity" + i);
            buffer.offer(capture);
            controlList.add(capture);

            // If the control list is larger than the buffer size, remove the oldest items
            while (controlList.size() > bufferSize) {
                controlList.removeFirst();
            }
        }

        final ChangeCatalogCapture firstActive = controlList.getFirst();

        // Verify the buffer state
        assertEquals(firstActive.version(), buffer.getEffectiveStartCatalogVersion());
        assertEquals(firstActive.index(), buffer.getEffectiveStartIndex());

        // Perform 10 random copy-to operations
        for (int i = 0; i < 10; i++) {
            // Generate a random start index for the copy operation
            final int startIndex = random.nextInt(captureCount - controlList.getFirst().index());
            int startSequenceNo = controlList.getFirst().index() + startIndex;

            // Create a WAL pointer for the start index
            final WalPointer walPointer = new WalPointer(1L, startSequenceNo);

            // Create a queue to hold the copied captures
            final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();

            try {
                // Copy captures from the buffer
                buffer.copyTo(walPointer, result);

                // Calculate the expected size of the copied captures
                final int expectedSize = controlList.size() - startIndex;

                // Verify the number of copied captures
                assertEquals(expectedSize, result.size(), "Incorrect number of captures copied for start index " + startSequenceNo);

                // Verify the copied captures against the control list
                for (int j = 0; j < expectedSize; j++) {
                    final ChangeCatalogCapture expected = controlList.get(startIndex + j);
                    final ChangeCatalogCapture actual = result.poll();
                    assertEquals(expected, actual, "Incorrect capture at position " + j + " for start index " + startSequenceNo);
                }
            } catch (OutsideScopeException e) {
                // This should not happen since we're skipping start indexes outside the buffer's scope
                fail("Unexpected OutsideScopeException for start index " + startSequenceNo);
            }
        }
    }

    /**
     * Fuzzy test that verifies it's possible to execute `offer` and `copyTo` in parallel
     * using a single (same instance) ring buffer implementation.
     * Verifies that the returned queue always has monotonically increasing index with step of size 1.
     */
    @Test
    @DisplayName("handle parallel offer and copyTo operations")
    void shouldHandleParallelOfferAndCopyToOperations() throws InterruptedException {
        // Create a buffer with a reasonable size
        final int bufferSize = 100;
        final ChangeCaptureRingBuffer<ChangeCatalogCapture> buffer = new ChangeCaptureRingBuffer<>(
			null, 1L, 0, 10L, bufferSize,
			ChangeCatalogCapture.class
        );

        // Create atomic variables for thread coordination
        final AtomicBoolean running = new AtomicBoolean(true);
        final AtomicInteger nextIndex = new AtomicInteger(0);
        final CountDownLatch startLatch = new CountDownLatch(1);

        // Create a thread pool
        final ExecutorService executor = Executors.newFixedThreadPool(2);

        // Create a list to store all captured results for verification
        final List<List<ChangeCatalogCapture>> allCapturedResults = new ArrayList<>();

        // Create a list to store exceptions
        final List<Exception> exceptions = new CopyOnWriteArrayList<>();

        // Submit the producer task (offer)
        executor.submit(() -> {
            try {
                // Wait for the start signal
                startLatch.await();

                // Keep offering new captures while running
                while (running.get()) {
                    final int index = nextIndex.getAndIncrement();
                    final ChangeCatalogCapture capture = createCapture(1L, index, "entity" + index);
                    buffer.offer(capture);

                    // Small delay to avoid overwhelming the buffer
                    Thread.sleep(1);
                }
            } catch (Exception e) {
                exceptions.add(e);
            }
        });

        // Submit the consumer task (copyTo)
        executor.submit(() -> {
            try {
                // Wait for the start signal
                startLatch.await();

                while (running.get()) {
                    final Queue<ChangeCatalogCapture> result = new ArrayDeque<>();

                    try {
                        // Start from the last read index + 1, or from 0 if this is the first read
                        buffer.copyTo(new WalPointer(1L, buffer.getEffectiveStartIndex() + 10), result);

                        // If we got results, update the last read index and store the results
                        if (!result.isEmpty()) {
                            final List<ChangeCatalogCapture> captureList = new ArrayList<>(result);
                            synchronized (allCapturedResults) {
                                allCapturedResults.add(captureList);
                            }
                        }
                    } catch (Exception e) {
                        exceptions.add(e);
                    }

                    // Small delay to avoid overwhelming the CPU
                    Thread.sleep(5);
                }
            } catch (Exception e) {
                exceptions.add(e);
            }
        });

        // Start both threads
        startLatch.countDown();

        // Let the threads run for a short time
        int sanityCheck = 0;
        do {
            Thread.sleep(25);
            sanityCheck++;
        } while (allCapturedResults.size() < 50 && sanityCheck < 1000);

        // Signal the threads to stop
        running.set(false);

        // Shutdown the executor and wait for the threads to finish
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);

        // Verify that we have captured some results
        assertTrue(exceptions.isEmpty(), "Exceptions occurred during execution: " + exceptions);

        // Flatten all captured results into a single list
        for (List<ChangeCatalogCapture> captureList : allCapturedResults) {
            // Verify that the indices are monotonically increasing with step size 1
            int previousIndex = -1;
            for (ChangeCatalogCapture capture : captureList) {
                if (previousIndex != -1) {
                    // If this is not the first capture, verify it's exactly one more than the previous
                    assertEquals(
                        previousIndex + 1, capture.index(),
                        "Index should increase by exactly 1, but found jump from " + previousIndex +
                            " to " + capture.index()
                    );
                }
                previousIndex = capture.index();
            }
        }

    }
}
