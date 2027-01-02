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

package io.evitadb.api.functional.reference;

import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.core.Evita;

import javax.annotation.Nonnull;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shared helpers of the tests comparing a query over owner rows with the same query proven to match nothing. Such a
 * query is only checked, and it must refuse exactly what the query over data refuses.
 *
 * Follows the same pattern as {@link io.evitadb.test.EvitaTestSupport}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
interface EmptyQueryTestSupport {

	/**
	 * Reads records and extra results via the public session.
	 *
	 * @param evita database to query
	 * @param query query to run
	 * @return query response
	 */
	@Nonnull
	static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
	}

	/**
	 * Requires the same query to be refused with the same exception class and message whether the owner rows exist
	 * or not, and the refusal over data to name what it is expected to name - otherwise two refusals raised for the
	 * same wrong reason would pass.
	 *
	 * @param empty database without owner rows
	 * @param populated database with matching owner rows
	 * @param query query refused by both databases
	 * @param type exact class of the refusal
	 * @param expectedFragment text the refusal over data must contain
	 * @return message of the refusal
	 */
	@Nonnull
	static String assertSameRefusal(
		@Nonnull Evita empty,
		@Nonnull Evita populated,
		@Nonnull Query query,
		@Nonnull Class<? extends RuntimeException> type,
		@Nonnull String expectedFragment
	) {
		return assertSameRefusal(populated, query, empty, query, type, expectedFragment);
	}

	/**
	 * Requires a query matching rows and a query proven to match nothing to be refused with the same exception class
	 * and message, and the refusal over data to name what it is expected to name.
	 *
	 * @param overData database answering the query over data
	 * @param dataQuery query planned over data
	 * @param checked database answering the checked query
	 * @param checkedQuery query proven to match nothing and only checked
	 * @param type exact class of the refusal
	 * @param expectedFragment text the refusal over data must contain
	 * @return message of the refusal
	 */
	@Nonnull
	static String assertSameRefusal(
		@Nonnull Evita overData,
		@Nonnull Query dataQuery,
		@Nonnull Evita checked,
		@Nonnull Query checkedQuery,
		@Nonnull Class<? extends RuntimeException> type,
		@Nonnull String expectedFragment
	) {
		final String message = assertThrowsExactly(type, () -> execute(overData, dataQuery)).getMessage();
		assertTrue(message.contains(expectedFragment), message);
		assertEquals(message, assertThrowsExactly(type, () -> execute(checked, checkedQuery)).getMessage());
		return message;
	}
}
