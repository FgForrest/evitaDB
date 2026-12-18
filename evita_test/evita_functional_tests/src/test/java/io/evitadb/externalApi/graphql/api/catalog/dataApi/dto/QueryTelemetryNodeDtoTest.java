/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.externalApi.graphql.api.catalog.dataApi.dto;

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanationSamples;
import io.evitadb.externalApi.api.catalog.dataApi.dto.QueryTelemetryDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.RankingExplanationDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.TextMatchingExplanationDto;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.dto.QueryTelemetryNodeDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the location and presence of the text-matching and ranking records in a flattened profile. */
@Tag(EXTERNAL_API)
@Tag(GRAPHQL)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("GraphQL query telemetry node conversion")
class QueryTelemetryNodeDtoTest {

	/** Checks that flattening preserves the record's presence and position. */
	@Nested
	@DisplayName("Flattened text-matching record")
	class FlattenedTextMatchingCases {

		/** Verifies that flattening carries the shared response DTO on the level-one node. */
		@Test
		@DisplayName("Keeps the shared text-matching DTO on the root step alone")
		void shouldPreserveTextMatchingAtRootWhenFlattening() {
			final TextMatchingExplanationDto record =
				TextMatchingExplanationDto.from(TextMatchingExplanationSamples.complete());
			assertNotNull(record);
			final List<QueryTelemetryNodeDto> nodes =
				QueryTelemetryNodeDto.flatten(telemetryTreeWithTextMatching(record));
			assertEquals(List.of(1, 2), nodes.stream().map(QueryTelemetryNodeDto::level).toList());
			assertSame(record, nodes.getFirst().textMatching());
			assertNull(nodes.getLast().textMatching());
		}

		/** Distinguishes a requested record for a query without text searches from an absent record. */
		@Test
		@DisplayName("Keeps an empty record when text matching was requested")
		void shouldKeepRequestedEmptyTextMatchingWhenFlattening() {
			final TextMatchingExplanationDto empty = new TextMatchingExplanationDto(List.of());
			final List<QueryTelemetryNodeDto> nodes =
				QueryTelemetryNodeDto.flatten(telemetryTreeWithTextMatching(empty));
			assertSame(empty, nodes.getFirst().textMatching());
			assertTrue(nodes.getFirst().textMatching().searches().isEmpty());
			assertNull(nodes.getLast().textMatching());
		}

		/** Checks that absent text matching remains null on the root as well as its child. */
		@Test
		@DisplayName("Leaves the record absent on every step when text matching was omitted")
		void shouldKeepTextMatchingAbsentWhenFlattening() {
			final List<QueryTelemetryNodeDto> nodes =
				QueryTelemetryNodeDto.flatten(telemetryTreeWithTextMatching(null));
			assertEquals(2, nodes.size());
			nodes.forEach(node -> assertNull(node.textMatching()));
		}
	}

	/** Checks that flattening keeps the ranking record on the step that carries it. */
	@Nested
	@DisplayName("Flattened ranking record")
	class FlattenedTextRankingCases {

		/** Verifies that flattening carries the shared response DTO on the child node and leaves the root empty. */
		@Test
		@DisplayName("Keeps the shared ranking DTO on its own step alone")
		void shouldPreserveRankingOnItsStepWhenFlattening() {
			final RankingExplanationDto record = new RankingExplanationDto(List.of(), List.of(), List.of());
			final QueryTelemetryDto child = new QueryTelemetryDto(
				"EXECUTION_SORT_AND_SLICE", 1, List.of(), List.of(), 1, "1 ns", 1, "1 ns",
				null, null, null, record, null
			);
			final QueryTelemetryDto root = new QueryTelemetryDto(
				"OVERALL", 0, List.of(child), List.of(), 2, "2 ns", 1, "1 ns", null, null, null, null, null
			);
			final List<QueryTelemetryNodeDto> nodes = QueryTelemetryNodeDto.flatten(root);
			assertEquals(List.of(1, 2), nodes.stream().map(QueryTelemetryNodeDto::level).toList());
			assertNull(nodes.getFirst().textRanking());
			assertSame(record, nodes.getLast().textRanking());
		}
	}

	/**
	 * Creates a profile with one child and the supplied root record.
	 *
	 * @param record text-matching record of the root, absent if omitted by the query
	 * @return profile tree as converted by the shared DTO
	 */
	@Nonnull
	private static QueryTelemetryDto telemetryTreeWithTextMatching(@Nullable TextMatchingExplanationDto record) {
		final QueryTelemetryDto child = new QueryTelemetryDto(
			"PLANNING", 1, List.of(), List.of(), 1, "1 ns", 1, "1 ns", null, null, null, null
		);
		return new QueryTelemetryDto(
			"OVERALL", 0, List.of(child), List.of(), 2, "2 ns", 1, "1 ns", null, null, record, null
		);
	}
}
