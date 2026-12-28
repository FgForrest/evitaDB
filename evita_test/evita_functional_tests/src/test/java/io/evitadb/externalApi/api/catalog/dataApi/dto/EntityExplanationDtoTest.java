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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.CutTerm;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.PlaceText;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextPlace;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.CutTermDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.ExplainedEntityDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.PlaceTextDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.SourceWordDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.TextPlaceDto;
import io.evitadb.externalApi.api.catalog.dataApi.dto.EntityExplanationDto.TextSourceDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.FILTER_RESULT_MISMATCH;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.ON_PAGE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus.NOT_EVALUATED;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus.WORDS_MISSING;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.FUZZY;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.PREFIX;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.COMPLETION_WITHDRAWN;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.CUT_BY_BUDGET;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate.EXACT_PART_DROP;
import static io.evitadb.api.requestResponse.schema.FulltextFieldKind.REFERENCE_ATTRIBUTE;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Covers explanation outcomes that require synthetic evidence. */
@Tag(EXTERNAL_API)
@Tag(FULLTEXT)
@DisplayName("Entity explanation DTO conversion")
class EntityExplanationDtoTest {
	/** Unconfigured mapper, like the REST one; null omission comes from the DTO's own annotations. */
	private static final ObjectMapper MAPPER = new ObjectMapper();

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

	/**
	 * Converts a composed reference-attribute place, an outdated own one, and each fate a cut term can carry. The
	 * three place strings differ, so a DTO that drops or swaps `reference` and `composedThrough` disagrees.
	 */
	@Test
	@DisplayName("Keeps reference attribute places and every cut term fate")
	void shouldPreserveReferencePlacesAndFates() {
		final EntityExplanation record = new EntityExplanation(List.of(
			new ExplainedEntity(5, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(),
				List.of(new TextSource(0, "filterBy › textMatches", "zircon", WORDS_MISSING, null,
					List.of(new SourceWord(0, "zircon", null,
						List.of(
							new CutTerm(0, "zirconia", FUZZY, 1, CUT_BY_BUDGET),
							new CutTerm(1, "zirc", PREFIX, 2, COMPLETION_WITHDRAWN),
							new CutTerm(2, "zircons", FUZZY, 3, EXACT_PART_DROP)
						),
						List.of(new PlaceText(new TextPlace(REFERENCE_ATTRIBUTE, "photos", "caption", "category"), 7,
							List.of("oak"), 0)),
						List.of())),
					List.of(new TextPlace(REFERENCE_ATTRIBUTE, "videos", "title", null)))))
		));
		final EntityExplanationDto expected = new EntityExplanationDto(List.of(
			new ExplainedEntityDto(5, ON_PAGE, LIVE, 1, List.of(), null, List.of(), List.of(),
				List.of(new TextSourceDto(0, "filterBy › textMatches", "zircon", WORDS_MISSING, null,
					List.of(new SourceWordDto(0, "zircon", null,
						List.of(
							new CutTermDto(0, "zirconia", FUZZY, 1, CUT_BY_BUDGET),
							new CutTermDto(1, "zirc", PREFIX, 2, COMPLETION_WITHDRAWN),
							new CutTermDto(2, "zircons", FUZZY, 3, EXACT_PART_DROP)
						),
						List.of(new PlaceTextDto(
							new TextPlaceDto(REFERENCE_ATTRIBUTE, "photos", "caption", "category"), 7,
							List.of("oak"), 0)),
						List.of())),
					List.of(new TextPlaceDto(REFERENCE_ATTRIBUTE, "videos", "title", null)))))
		));

		final EntityExplanationDto converted = EntityExplanationDto.from(record);

		assertEquals(expected, converted);
		final JsonNode source = MAPPER.valueToTree(converted).at("/entities/0/textSources/0");
		assertEquals("photos", source.at("/words/0/storedText/0/place/reference").textValue());
		assertEquals("videos", source.at("/outdatedPlaces/0/reference").textValue());
		assertFalse(source.at("/outdatedPlaces/0").has("composedThrough"));
	}

	/** Preserves the absent record on steps that carry no explanation. */
	@Test
	@DisplayName("Keeps an absent record null")
	void shouldKeepAbsentRecordNull() {
		assertNull(EntityExplanationDto.from(null));
	}
}
