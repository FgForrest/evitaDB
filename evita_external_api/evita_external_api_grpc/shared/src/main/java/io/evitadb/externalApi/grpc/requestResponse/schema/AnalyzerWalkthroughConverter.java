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

import com.google.protobuf.StringValue;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.PhaseDefinitions;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SearchWord;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.SideRows;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.StepToken;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TextRow;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.TokenRow;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

/**
 * Converts an analyzer walkthrough between Java and gRPC: the definition applied to each phase, the ordered rows of
 * both analysis sides and the exact-match outcome of each search word.
 */
public final class AnalyzerWalkthroughConverter {

	/** Prevents instantiation of this utility. */
	private AnalyzerWalkthroughConverter() {
	}

	/**
	 * Encodes the definition selected for each phase, both analysis sides and their search-word verdicts.
	 *
	 * @param walkthrough the result of analyzing the samples
	 * @return the result on the wire
	 */
	@Nonnull
	public static GrpcAnalyzerWalkthrough toGrpcAnalyzerWalkthrough(@Nonnull AnalyzerWalkthrough walkthrough) {
		final PhaseDefinitions definitions = walkthrough.phaseDefinitions();
		return GrpcAnalyzerWalkthrough.newBuilder()
			.setAnalyzer(walkthrough.analyzer())
			.setLocale(EvitaDataTypesConverter.toGrpcLocale(walkthrough.locale()))
			.setPhaseDefinitions(GrpcAnalyzerWalkthrough.PhaseDefinitions.newBuilder()
				.setText(EvitaDataTypesConverter.toGrpcLocale(definitions.text()))
				.setSplitting(EvitaDataTypesConverter.toGrpcLocale(definitions.splitting()))
				.setWords(EvitaDataTypesConverter.toGrpcLocale(definitions.words())))
			.setIndexSide(toGrpcSide(walkthrough.indexSide()))
			.setSearchSide(toGrpcSide(walkthrough.searchSide()))
			.addAllSearchWords(walkthrough.searchWords().stream()
				.map(AnalyzerWalkthroughConverter::toGrpcSearchWord).toList())
			.build();
	}

	/**
	 * Decodes the definition selected for each phase, both analysis sides and their search-word verdicts.
	 *
	 * @param walkthrough the result on the wire
	 * @return the walkthrough in its Java representation
	 */
	@Nonnull
	public static AnalyzerWalkthrough toAnalyzerWalkthrough(@Nonnull GrpcAnalyzerWalkthrough walkthrough) {
		final GrpcAnalyzerWalkthrough.PhaseDefinitions definitions = walkthrough.getPhaseDefinitions();
		return new AnalyzerWalkthrough(
			walkthrough.getAnalyzer(),
			EvitaDataTypesConverter.toLocale(walkthrough.getLocale()),
			new PhaseDefinitions(
				toPhaseLocale(definitions.getText(), "text"),
				toPhaseLocale(definitions.getSplitting(), "splitting"),
				toPhaseLocale(definitions.getWords(), "words")
			),
			toSideRows(walkthrough.getIndexSide()),
			toSideRows(walkthrough.getSearchSide()),
			walkthrough.getSearchWordsList().stream().map(AnalyzerWalkthroughConverter::toSearchWord).toList()
		);
	}

	/**
	 * Decodes the language of a required phase definition. The root tag represents the all-languages definition.
	 *
	 * @param definition phase definition in the trace response
	 * @param phase name of the phase supplying the definition
	 * @return the locale of the definition, including `Locale.ROOT` for `und`
	 */
	@Nonnull
	private static Locale toPhaseLocale(@Nonnull GrpcLocale definition, @Nonnull String phase) {
		final String languageTag = definition.getLanguageTag();
		final Locale locale = Locale.forLanguageTag(languageTag);
		Assert.isPremiseValid(!Locale.ROOT.equals(locale) || "und".equals(languageTag),
			() -> "TraceAnalyzer returned a missing or invalid " + phase + " phase definition: `" + languageTag + "`.");
		return locale;
	}

	/**
	 * Encodes a side, keeping the rows in order within each phase.
	 *
	 * @param side the intermediate results of one analysis side
	 * @return the intermediate results on the wire
	 */
	@Nonnull
	private static GrpcAnalyzerWalkthroughSide toGrpcSide(@Nonnull SideRows side) {
		return GrpcAnalyzerWalkthroughSide.newBuilder()
			.setNormalizedText(side.normalizedText())
			.addAllTextRows(side.textRows().stream().map(AnalyzerWalkthroughConverter::toGrpcTextRow).toList())
			.addAllSplittingRows(
				side.splittingRows().stream().map(AnalyzerWalkthroughConverter::toGrpcTokenRow).toList()
			)
			.addAllWordsRows(side.wordsRows().stream().map(AnalyzerWalkthroughConverter::toGrpcTokenRow).toList())
			.build();
	}

	/**
	 * Decodes a side, keeping text, splitting and words rows in their own phases.
	 *
	 * @param side the ordered intermediate results on the wire
	 * @return one side of the Java walkthrough
	 */
	@Nonnull
	private static SideRows toSideRows(@Nonnull GrpcAnalyzerWalkthroughSide side) {
		return new SideRows(
			side.getNormalizedText(),
			side.getTextRowsList().stream().map(AnalyzerWalkthroughConverter::toTextRow).toList(),
			side.getSplittingRowsList().stream().map(AnalyzerWalkthroughConverter::toTokenRow).toList(),
			side.getWordsRowsList().stream().map(AnalyzerWalkthroughConverter::toTokenRow).toList()
		);
	}

	/**
	 * Encodes one text result, with a present wrapper even when the transformed text is empty.
	 *
	 * @param row the declared text step and its result
	 * @return the text result on the wire
	 */
	@Nonnull
	private static GrpcAnalyzerWalkthroughTextRow toGrpcTextRow(@Nonnull TextRow row) {
		final GrpcAnalyzerWalkthroughTextRow.Builder builder = GrpcAnalyzerWalkthroughTextRow.newBuilder()
			.setStep(AnalysisStepConverter.toGrpcAnalysisStep(row.step()))
			.setSkipped(row.skipped());
		if (row.text() != null) {
			builder.setText(StringValue.of(row.text()));
		}
		return builder.build();
	}

	/**
	 * Decodes one text result, representing an absent output as null.
	 *
	 * @param row the declared text step and its wire result
	 * @return the Java text result
	 */
	@Nonnull
	private static TextRow toTextRow(@Nonnull GrpcAnalyzerWalkthroughTextRow row) {
		return new TextRow(AnalysisStepConverter.toAnalysisStep(row.getStep()), row.getSkipped(),
			row.hasText() ? row.getText().getValue() : null);
	}

	/**
	 * Encodes one token-producing step, preserving emitted and removed token order.
	 *
	 * @param row the declared token-producing step and its result
	 * @return the token row on the wire
	 */
	@Nonnull
	private static GrpcAnalyzerWalkthroughTokenRow toGrpcTokenRow(@Nonnull TokenRow row) {
		return GrpcAnalyzerWalkthroughTokenRow.newBuilder()
			.setStep(AnalysisStepConverter.toGrpcAnalysisStep(row.step()))
			.setSkipped(row.skipped())
			.addAllTokens(row.tokens().stream().map(AnalyzerWalkthroughConverter::toGrpcToken).toList())
			.addAllRemovedTokens(row.removedTokens().stream().map(AnalyzerWalkthroughConverter::toGrpcToken).toList())
			.build();
	}

	/**
	 * Decodes one token-producing step and both of its ordered token lists.
	 *
	 * @param row the declared token-producing step and its wire result
	 * @return the Java token row
	 */
	@Nonnull
	private static TokenRow toTokenRow(@Nonnull GrpcAnalyzerWalkthroughTokenRow row) {
		return new TokenRow(
			AnalysisStepConverter.toAnalysisStep(row.getStep()),
			row.getSkipped(),
			row.getTokensList().stream().map(AnalyzerWalkthroughConverter::toStepToken).toList(),
			row.getRemovedTokensList().stream().map(AnalyzerWalkthroughConverter::toStepToken).toList()
		);
	}

	/**
	 * Encodes a token with its offsets and positions verbatim.
	 *
	 * @param token the token emitted by an analysis step
	 * @return the token on the wire
	 */
	@Nonnull
	private static GrpcAnalyzerWalkthroughToken toGrpcToken(@Nonnull StepToken token) {
		return GrpcAnalyzerWalkthroughToken.newBuilder()
			.setTerm(token.term())
			.setStartOffset(token.startOffset())
			.setEndOffset(token.endOffset())
			.setPosition(token.position())
			.setWordPosition(token.wordPosition())
			.build();
	}

	/**
	 * Decodes a token, including offsets outside the sample and unmatched word positions.
	 *
	 * @param token the token on the wire
	 * @return the Java token with the original offsets and positions
	 */
	@Nonnull
	private static StepToken toStepToken(@Nonnull GrpcAnalyzerWalkthroughToken token) {
		return new StepToken(token.getTerm(), token.getStartOffset(), token.getEndOffset(), token.getPosition(),
			token.getWordPosition());
	}

	/**
	 * Encodes an original search word, keeping one wrapper for every alternatives group.
	 *
	 * @param word the original search word and its verdict
	 * @return the word and its verdict on the wire
	 */
	@Nonnull
	private static GrpcAnalyzerWalkthroughSearchWord toGrpcSearchWord(@Nonnull SearchWord word) {
		return GrpcAnalyzerWalkthroughSearchWord.newBuilder()
			.setSurface(word.surface())
			.setStartOffset(word.startOffset())
			.setEndOffset(word.endOffset())
			.addAllAlternatives(word.alternatives().stream()
				.map(group -> GrpcAnalyzerWalkthroughAlternatives.newBuilder().addAllTerms(group).build()).toList())
			.setOutcome(EvitaEnumConverter.toGrpcWordMatch(word.outcome()))
			.build();
	}

	/**
	 * Decodes a search word, retaining empty groups in their original positions.
	 *
	 * @param word the original search word and its wire verdict
	 * @return the Java search word and its exact-match verdict
	 */
	@Nonnull
	private static SearchWord toSearchWord(@Nonnull GrpcAnalyzerWalkthroughSearchWord word) {
		return new SearchWord(
			word.getSurface(),
			word.getStartOffset(),
			word.getEndOffset(),
			word.getAlternativesList().stream()
				.<List<String>>map(GrpcAnalyzerWalkthroughAlternatives::getTermsList).toList(),
			EvitaEnumConverter.toWordMatch(word.getOutcome())
		);
	}
}
