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

package io.evitadb.api.query.require;

import io.evitadb.exception.EvitaInvalidUsageException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.Arrays;
import java.util.stream.IntStream;

import static io.evitadb.api.query.QueryConstraints.explainMissingPrimaryKeys;
import static io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys.MAX_DISTINCT_PRIMARY_KEYS;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/** Tests the construction and representation of the explained primary keys requirement. */
@DisplayName("Explaining primary keys in query telemetry")
@Tag(CONTRACT)
@Tag(REQUIRE)
@Tag(FULLTEXT)
class QueryTelemetryExplainMissingPrimaryKeysTest {

	/** At least one defined key makes the constraint applicable. */
	@Test
	void shouldRequireAtLeastOneKeyToApply() {
		assertFalse(explainMissingPrimaryKeys().isApplicable());
		assertFalse(explainMissingPrimaryKeys(new int[0]).isApplicable());
		assertFalse(explainMissingPrimaryKeys(new Integer[]{null}).isApplicable());
		assertTrue(explainMissingPrimaryKeys(0).isApplicable());
	}

	/** Argument order, duplicates and sign are part of the EvitaQL representation and equality. */
	@Test
	void shouldPreserveTheKeysAsWritten() {
		final QueryTelemetryExplainMissingPrimaryKeys constraint = explainMissingPrimaryKeys(3, -2, 0, -2);
		assertArrayEquals(new int[]{3, -2, 0, -2}, constraint.getPrimaryKeys());
		assertEquals("explainMissingPrimaryKeys(3,-2,0,-2)", constraint.toString());
		assertEquals(explainMissingPrimaryKeys(new int[]{3, -2, 0, -2}), constraint);
		assertEquals(explainMissingPrimaryKeys(3, null, -2, 0, -2), constraint);
		assertNotEquals(explainMissingPrimaryKeys(-2, 0, 3, -2), constraint);
		assertNotEquals(explainMissingPrimaryKeys(3, -2, 0), constraint);
	}

	/** A clone has its own argument sequence and leaves the original intact. */
	@Test
	void shouldCloneWithReplacementKeys() {
		final QueryTelemetryExplainMissingPrimaryKeys constraint = explainMissingPrimaryKeys(7);
		assertEquals(
			explainMissingPrimaryKeys(-3, 0, -3),
			constraint.cloneWithArguments(new Serializable[]{-3, 0, -3})
		);
		assertArrayEquals(new int[]{7}, constraint.getPrimaryKeys());
	}

	/** The bound applies to distinct keys and reports the count when exceeded. */
	@Test
	void shouldLimitTheNumberOfDistinctKeys() {
		assertEquals(20, MAX_DISTINCT_PRIMARY_KEYS);
		final int[] atLimit = IntStream.range(-10, 10).toArray();
		assertArrayEquals(atLimit, explainMissingPrimaryKeys(atLimit).getPrimaryKeys());
		final int[] oneDuplicate = Arrays.copyOf(atLimit, atLimit.length + 1);
		assertArrayEquals(oneDuplicate, explainMissingPrimaryKeys(oneDuplicate).getPrimaryKeys());
		final int[] overLimit = IntStream.range(-10, 11).toArray();
		final EvitaInvalidUsageException exception = assertThrows(
			EvitaInvalidUsageException.class, () -> explainMissingPrimaryKeys(overLimit)
		);
		assertTrue(exception.getMessage().contains("at most 20 distinct primary keys, but received 21"));
	}

	/** Native Java deserialization applies the bound even though it bypasses the constructor. */
	@Test
	@DisplayName("Rejects more than 20 distinct keys when reading a native Java object stream")
	void shouldRejectTooManyKeysWhenReadingJavaObjectStream() throws IOException {
		final int[] keys = IntStream.rangeClosed(1, 21).map(key -> Math.min(key, 20)).toArray();
		final QueryTelemetryExplainMissingPrimaryKeys part = explainMissingPrimaryKeys(keys);
		part.getArguments()[20] = 21;
		final InvalidObjectException exception = assertInvalidJavaObjectStream(part);
		assertTrue(exception.getMessage().contains("at most 20 distinct primary keys, but received 21"));
		assertInstanceOf(EvitaInvalidUsageException.class, exception.getCause());
	}

	/** A null argument is rejected before the restored constraint can be used. */
	@Test
	@DisplayName("Rejects null keys when reading a native Java object stream")
	void shouldRejectNullKeyWhenReadingJavaObjectStream() throws IOException {
		final QueryTelemetryExplainMissingPrimaryKeys part = explainMissingPrimaryKeys(1, 2);
		part.getArguments()[0] = null;
		final InvalidObjectException exception = assertInvalidJavaObjectStream(part);
		assertTrue(exception.getMessage().contains("requires non-null Integer primary keys"));
	}

	/** Verifies that native Java deserialization rejects the invalid constraint. */
	@Nonnull
	private static InvalidObjectException assertInvalidJavaObjectStream(
		@Nonnull QueryTelemetryExplainMissingPrimaryKeys part
	) throws IOException {
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (final ObjectOutputStream output = new ObjectOutputStream(bytes)) {
			output.writeObject(part);
		}
		try (final ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
			return assertThrows(InvalidObjectException.class, input::readObject);
		}
	}
}
