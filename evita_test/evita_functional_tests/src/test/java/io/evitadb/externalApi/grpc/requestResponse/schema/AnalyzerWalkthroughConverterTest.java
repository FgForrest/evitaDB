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


package io.evitadb.externalApi.grpc.requestResponse.schema;

import com.google.protobuf.InvalidProtocolBufferException;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.PhaseDefinitions;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SearchWord;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SideRows;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TextRow;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.generated.GrpcAnalyzerWalkthrough;
import io.evitadb.externalApi.grpc.generated.GrpcAnalyzerWalkthroughSearchWord;
import io.evitadb.externalApi.grpc.generated.GrpcWordMatch;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerWalkthrough;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch.*;
import static io.evitadb.externalApi.grpc.requestResponse.schema.AnalyzerWalkthroughConverter.*;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks the protobuf representation of analyzer walkthroughs without a server. */
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(FULLTEXT)
@DisplayName("Analyzer walkthrough protobuf conversion")
class AnalyzerWalkthroughConverterTest {

	/** Covers ordered row data, wire presence and exact-match outcomes. */
	@Nested
	@DisplayName("Walkthrough wire rows")
	class WireRows {

		/**
		 * Real analysis and boundary values survive protobuf serialization and conversion.
		 *
		 * @throws InvalidProtocolBufferException if protobuf cannot decode the serialized walkthrough
		 */
		@Test
		@DisplayName("Round-trips real analysis and every exceptional row value")
		void shouldRoundTripEveryRowKindWhenConvertedThroughGrpc() throws InvalidProtocolBufferException {
			final AnalyzerWalkthrough analyzed = FulltextAnalyzerWalkthrough.analyze(
				FulltextAnalysisTestSupport.SCHEMA, new AnalysisStepRegistry(), "html-text", Locale.ENGLISH,
				"<b>The coat</b>", "the coat jackets"
			);
			assertEquals(List.of(DROPPED, FOUND, NOT_FOUND),
				analyzed.searchWords().stream().map(SearchWord::outcome).toList());
			assertTrue(analyzed.searchSide().textRows().stream().anyMatch(row -> row.skipped() && row.text() == null));
			assertFalse(analyzed.indexSide().splittingRows().isEmpty());
			assertTrue(analyzed.searchSide().wordsRows().stream().anyMatch(row -> !row.removedTokens().isEmpty()));
			assertTrue(analyzed.searchSide().wordsRows().stream().anyMatch(row -> row.step().name().equals("stop-words")
				&& row.step().parameters().values().stream().anyMatch(value -> value.getClass().isArray())));
			assertEquals(analyzed, toAnalyzerWalkthrough(
				GrpcAnalyzerWalkthrough.parseFrom(toGrpcAnalyzerWalkthrough(analyzed).toByteArray())
			));

			final StepToken outside = new StepToken("coat", 12, 16, 5, -1);
			final SideRows synthetic = new SideRows(
				"",
				List.of(new TextRow(htmlStrip(), false, ""), new TextRow(htmlStrip(), true, null)),
				List.of(new TokenRow(standardTokenizer(), false, List.of(outside), List.of())),
				List.of(new TokenRow(stopWords(englishStopWords()), true, List.of(), List.of()))
			);
			final AnalyzerWalkthrough augmented = new AnalyzerWalkthrough(
				analyzed.analyzer(), analyzed.locale(),
				new PhaseDefinitions(Locale.ENGLISH, Locale.ROOT, Locale.ENGLISH), analyzed.indexSide(), synthetic,
				List.of(new SearchWord("coat", 12, 16, List.of(List.of("coat"), List.of()), FOUND))
			);
			final GrpcAnalyzerWalkthrough wire =
				GrpcAnalyzerWalkthrough.parseFrom(toGrpcAnalyzerWalkthrough(augmented).toByteArray());
			assertEquals("en", wire.getPhaseDefinitions().getText().getLanguageTag());
			assertTrue(wire.getSearchSide().getTextRows(0).hasText());
			assertFalse(wire.getSearchSide().getTextRows(1).hasText());
			assertEquals(2, wire.getSearchWords(0).getAlternativesCount());
			assertEquals(augmented, toAnalyzerWalkthrough(wire));
		}

		/**
		 * The phase definitions survive protobuf serialization independently of the requested locale.
		 *
		 * @param requestedTag the language tag of the requested locale
		 * @param expectedWordsTag the language tag of the words definition the request selects
		 * @throws InvalidProtocolBufferException if protobuf cannot decode the serialized walkthrough
		 */
		@ParameterizedTest(name = "requested {0} -> words definition {1}")
		@CsvSource({"cs-CZ, cs", "fr, und"})
		@DisplayName("Round-trips phase definitions for regional Czech and French fallback")
		void shouldRoundTripPhaseDefinitionsWhenRequestedLocaleIsRegionalOrFallsBack(
			@Nonnull String requestedTag, @Nonnull String expectedWordsTag
		) throws InvalidProtocolBufferException {
			final AnalyzerWalkthrough analyzed = FulltextAnalyzerWalkthrough.analyze(
				FulltextAnalysisTestSupport.SCHEMA, new AnalysisStepRegistry(), "text",
				Locale.forLanguageTag(requestedTag), "kabát", null
			);
			final GrpcAnalyzerWalkthrough wire =
				GrpcAnalyzerWalkthrough.parseFrom(toGrpcAnalyzerWalkthrough(analyzed).toByteArray());
			assertTrue(wire.hasPhaseDefinitions());
			final GrpcAnalyzerWalkthrough.PhaseDefinitions phaseDefinitions = wire.getPhaseDefinitions();
			assertEquals("und", phaseDefinitions.getText().getLanguageTag());
			assertEquals("und", phaseDefinitions.getSplitting().getLanguageTag());
			assertEquals(expectedWordsTag, phaseDefinitions.getWords().getLanguageTag());
			assertEquals(analyzed, toAnalyzerWalkthrough(wire));
		}

		/** The server supplies a language tag for every phase, including explicitly selected root definitions. */
		@Test
		@DisplayName("Rejects a missing phase definition in the trace response")
		void shouldThrowExceptionWhenTheTraceOmitsAPhaseDefinition() {
			final AnalyzerWalkthrough analyzed = FulltextAnalyzerWalkthrough.analyze(
				FulltextAnalysisTestSupport.SCHEMA, new AnalysisStepRegistry(), "text", Locale.ENGLISH, "coat", null
			);
			final GrpcAnalyzerWalkthrough.Builder wire = toGrpcAnalyzerWalkthrough(analyzed).toBuilder();
			wire.getPhaseDefinitionsBuilder().clearSplitting();

			final GenericEvitaInternalError error = assertThrows(
				GenericEvitaInternalError.class, () -> toAnalyzerWalkthrough(wire.build())
			);
			assertTrue(error.getMessage().contains("splitting phase definition"), error.getMessage());
		}

		/** Both an omitted verdict and an unknown enum number are refused. */
		@Test
		@DisplayName("Refuses unspecified and unrecognized word outcomes")
		void shouldRefuseUnspecifiedWordMatchWhenReadingResponse() {
			final AnalyzerWalkthrough analyzed = FulltextAnalyzerWalkthrough.analyze(
				FulltextAnalysisTestSupport.SCHEMA, new AnalysisStepRegistry(), "text", Locale.ENGLISH, "coat", null
			);
			final GrpcAnalyzerWalkthrough valid = toGrpcAnalyzerWalkthrough(analyzed);
			final GrpcAnalyzerWalkthroughSearchWord.Builder word = valid.getSearchWords(0).toBuilder();
			final GrpcAnalyzerWalkthrough unspecified = valid.toBuilder()
				.setSearchWords(0, word.clearOutcome()).build();
			assertEquals(GrpcWordMatch.WORD_MATCH_UNSPECIFIED, unspecified.getSearchWords(0).getOutcome());
			assertThrows(EvitaInvalidUsageException.class, () -> toAnalyzerWalkthrough(unspecified));
			final GrpcAnalyzerWalkthrough unrecognized = valid.toBuilder()
				.setSearchWords(0, word.setOutcomeValue(42)).build();
			assertEquals(GrpcWordMatch.UNRECOGNIZED, unrecognized.getSearchWords(0).getOutcome());
			assertThrows(EvitaInvalidUsageException.class, () -> toAnalyzerWalkthrough(unrecognized));
		}
	}
}
