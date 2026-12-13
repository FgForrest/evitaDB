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

package io.evitadb.externalApi.api.catalog.dataApi.dto;

import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.ExplainedEntityDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.TextSourceDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.FILTER_RESULT_MISMATCH;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus.NOT_EVALUATED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Covers explanation outcomes that require synthetic evidence. */
@Tag(EXTERNAL_API)
@Tag(FULLTEXT)
@DisplayName("Entity explanation DTO conversion")
class EntityExplanationDtoTest {

	/** Converts an engine diagnostic disagreement with no evaluation available for its text search. */
	@Test
	@DisplayName("Keeps a filter-result mismatch and its unevaluated text source")
	void shouldPreserveFilterResultMismatchAndUnevaluatedSource() {
		final EntityExplanation record = new EntityExplanation(List.of(
			new ExplainedEntity(-17, FILTER_RESULT_MISMATCH, LIVE, null, List.of(), null, List.of(), List.of(),
				List.of(new TextSource(2, "filterBy › or › textMatches[1]", "quartz", NOT_EVALUATED, null,
					List.of(), List.of())))
		));
		final EntityExplanationDto expected = new EntityExplanationDto(List.of(
			new ExplainedEntityDto(-17, FILTER_RESULT_MISMATCH, LIVE, null, List.of(), null, List.of(), List.of(),
				List.of(new TextSourceDto(2, "filterBy › or › textMatches[1]", "quartz", NOT_EVALUATED, null,
					List.of(), List.of())))
		));
		assertEquals(expected, EntityExplanationDto.from(record));
	}

	/** Preserves the absent record on steps that carry no explanation. */
	@Test
	@DisplayName("Keeps an absent record null")
	void shouldKeepAbsentRecordNull() {
		assertNull(EntityExplanationDto.from(null));
	}
}
