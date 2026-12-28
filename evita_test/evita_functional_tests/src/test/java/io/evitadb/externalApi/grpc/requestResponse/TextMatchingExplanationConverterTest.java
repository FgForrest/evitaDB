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

package io.evitadb.externalApi.grpc.requestResponse;

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.ProtocolMessageEnum;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanationSamples;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.generated.GrpcEntityScope;
import io.evitadb.externalApi.grpc.generated.GrpcFulltextFieldKind;
import io.evitadb.externalApi.grpc.generated.GrpcFulltextTermExactness;
import io.evitadb.externalApi.grpc.generated.GrpcFulltextVariantOrigin;
import io.evitadb.externalApi.grpc.generated.GrpcLocale;
import io.evitadb.externalApi.grpc.generated.GrpcTextMatchingExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcTextMatchingExplanation.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;
import static io.evitadb.externalApi.grpc.requestResponse.TextMatchingExplanationConverter.*;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the contents and presence rules of the text-matching wire record. */
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@DisplayName("Text-matching explanation gRPC conversion")
@Tag(FULLTEXT)
class TextMatchingExplanationConverterTest {

	/**
	 * Builds the complete expected payload directly with the generated protobuf field setters.
	 *
	 * @return the expected wire message for the complete Java sample
	 */
	@Nonnull
	private static GrpcTextMatchingExplanation expectedCompleteTextMatchingMessage() {
		final GrpcLocale locale = GrpcLocale.newBuilder().setLanguageTag("cs-CZ").build();
		return GrpcTextMatchingExplanation.newBuilder()
			.addSearches(GrpcTextSearch.newBuilder()
				.setSource(4)
				.setPath("filterBy › textMatches[0]")
				.setText("two-coats wear-wome")
				.setLocale(locale)
				.setScope(GrpcEntityScope.SCOPE_ARCHIVED)
				.setNegated(true)
				.setOutcome(GrpcSearchOutcome.SEARCH_OUTCOME_PREPARED)
				.setPreparation(expectedCompleteTextMatchingPreparation()))
			.addSearches(GrpcTextSearch.newBuilder()
				.setSource(5)
				.setPath("filterBy › textMatches[1]")
				.setText("amber")
				.setLocale(locale)
				.setScope(GrpcEntityScope.SCOPE_ARCHIVED)
				.setNegated(false)
				.setOutcome(GrpcSearchOutcome.SEARCH_OUTCOME_MATCHES_NOTHING)
				.setEmptyReason(GrpcEmptyReason.EMPTY_REASON_NO_SEARCHABLE_PLACE))
			.build();
	}

	/**
	 * Builds the preparation with literal groups, places, word parts and budget passes in wire order.
	 *
	 * @return the protobuf preparation for the complete sample's first search
	 */
	@Nonnull
	private static GrpcSearchPreparation expectedCompleteTextMatchingPreparation() {
		return GrpcSearchPreparation.newBuilder()
			.addGroups(GrpcSearchGroup.newBuilder()
				.setGroup(38)
				.addAnalyzers("english")
				.addAnalyzers("englishAlias"))
			.addGroups(GrpcSearchGroup.newBuilder()
				.setGroup(39)
				.addAnalyzers("synonymsThenEnglish")
				.addAnalyzers("synonymsThenEnglishAlias")
				.setThrough("categories")
				.setTargetScope(GrpcEntityScope.SCOPE_ARCHIVED))
			.addPlaces(GrpcSearchPlace.newBuilder()
				.setPlace(40)
				.setGroup(38)
				.setKind(GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ATTRIBUTE)
				.setName("title"))
			.addPlaces(GrpcSearchPlace.newBuilder()
				.setPlace(41)
				.setGroup(38)
				.setKind(GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ASSOCIATED_DATA)
				.setName("description"))
			.addPlaces(GrpcSearchPlace.newBuilder()
				.setPlace(46)
				.setGroup(38)
				.setKind(GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_REFERENCE_ATTRIBUTE)
				.setReference("topics")
				.setName("label")
				.setSkipped(GrpcSkipReason.SKIP_REASON_OUTDATED))
			.addPlaces(GrpcSearchPlace.newBuilder()
				.setPlace(42)
				.setGroup(39)
				.setKind(GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ATTRIBUTE)
				.setName("name"))
			.addPlaces(GrpcSearchPlace.newBuilder()
				.setPlace(43)
				.setGroup(39)
				.setKind(GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ATTRIBUTE)
				.setName("heading"))
			.addWords(GrpcQueryWord.newBuilder()
				.setWord(44)
				.setText("two-coats")
				.setStartOffset(45)
				.setEndOffset(54)
				.setUnfinished(false)
				.addParts(GrpcWordPart.newBuilder().setText("two").setStartOffset(47).setEndOffset(48))
				.addParts(GrpcWordPart.newBuilder().setText("coats").setStartOffset(49).setEndOffset(53))
				.addGroups(expectedCompleteOwnTextMatchingGroup())
				.addGroups(GrpcWordInGroup.newBuilder()
					.setGroup(39)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_STOP_WORD)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_CHAIN_EMPTY)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_WITHDRAWN)))
			.addWords(GrpcQueryWord.newBuilder()
				.setWord(55)
				.setText("wear-wome")
				.setStartOffset(56)
				.setEndOffset(91)
				.setUnfinished(true)
				.addParts(GrpcWordPart.newBuilder().setText("wear").setStartOffset(57).setEndOffset(59))
				.addParts(GrpcWordPart.newBuilder().setText("wome").setStartOffset(87).setEndOffset(90))
				.addGroups(expectedCompleteComposedTextMatchingGroup())
				.addGroups(GrpcWordInGroup.newBuilder()
					.setGroup(38)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_WITHDRAWN)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_CHAIN_EMPTY)
					.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_STOP_WORD)))
			.addBudget(GrpcBudgetPass.newBuilder()
				.setUnit(GrpcBudgetUnit.BUDGET_UNIT_TARGET_AND_OWNER_POSTINGS)
				.setLimit(3_000_000_303L)
				.setReserved(3_000_000_301L)
				.setStop(GrpcBudgetStop.BUDGET_STOP_RESERVATION_OVER_LIMIT)
				.setFirstCut(GrpcFirstCut.newBuilder().setWord(63).setGroup(64).setPart(65).setTerm("cost"))
				.setLifting(GrpcLiftingWork.newBuilder()
					.setAttempts(66)
					.setReused(67)
					.setTargetsRead(3_000_000_401L)
					.setOwnerLookups(3_000_000_402L)
					.setOwnerPostings(3_000_000_403L)))
			.addBudget(GrpcBudgetPass.newBuilder()
				.setUnit(GrpcBudgetUnit.BUDGET_UNIT_POSTINGS)
				.setLimit(3_000_000_304L)
				.setReserved(3_000_000_302L)
				.setStop(GrpcBudgetStop.BUDGET_STOP_WITHIN_LIMIT))
			.build();
	}

	/**
	 * Builds the first word's own-field evidence with literal variants, rows, omissions and cap counts.
	 *
	 * @return the protobuf group detail for the first word in the owner's fields
	 */
	@Nonnull
	private static GrpcWordInGroup expectedCompleteOwnTextMatchingGroup() {
		return GrpcWordInGroup.newBuilder()
			.setGroup(38)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_SEARCHED)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_KEPT_FOR_COMPLETION)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_STOP_WORD)
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(6)
				.setLane(GrpcVariantLane.VARIANT_LANE_ANALYZED)
				.setTerm("unlisted")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(7)
				.setLane(GrpcVariantLane.VARIANT_LANE_SURFACE_FORM)
				.setTerm("jackets")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(8)
				.setLane(GrpcVariantLane.VARIANT_LANE_ANALYZED)
				.setTerm("coat")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_SYNONYM)
				.addSynonymSpellings("coats")
				.addSynonymSpellings("overcoats"))
			.addExpansions(GrpcTermExpansion.newBuilder()
				.setPart(16)
				.setTerm("jacket")
				.setKind(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_EXACT)
				.setDistance(17)
				.setDocuments(3_000_000_101L)
				.addPlaces(40)
				.addPlaces(41)
				.setFate(GrpcTermFate.TERM_FATE_KEPT)
				.setVariant(1))
			.addExpansions(GrpcTermExpansion.newBuilder()
				.setPart(20)
				.setTerm("cost")
				.setKind(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_FUZZY)
				.setDistance(21)
				.setDocuments(3_000_000_102L)
				.addPlaces(40)
				.addPlaces(41)
				.setFate(GrpcTermFate.TERM_FATE_CUT_BY_BUDGET)
				.setVariant(2))
			.addOmitted(GrpcOmittedTerms.newBuilder().setFate(GrpcTermFate.TERM_FATE_COMPLETION_WITHDRAWN).setCount(24))
			.addOmitted(GrpcOmittedTerms.newBuilder().setFate(GrpcTermFate.TERM_FATE_EXACT_PART_DROP).setCount(75))
			.addCap(GrpcCapOutcome.newBuilder()
				.setPart(25)
				.setLeg(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_FUZZY)
				.setKept(26)
				.setDropped(27)
				.setLimit(28))
			.addCap(GrpcCapOutcome.newBuilder()
				.setPart(76)
				.setLeg(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_PREFIX)
				.setKept(77)
				.setDropped(78)
				.setLimit(79))
			.build();
	}

	/**
	 * Builds the unfinished word's composed evidence with literal witness indices and lift values.
	 *
	 * @return the protobuf group detail for the second word in the target fields
	 */
	@Nonnull
	private static GrpcWordInGroup expectedCompleteComposedTextMatchingGroup() {
		return GrpcWordInGroup.newBuilder()
			.setGroup(39)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_SEARCHED)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_KEPT_FOR_COMPLETION)
			.addOutcomes(GrpcWordOutcome.WORD_OUTCOME_CHAIN_EMPTY)
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(9)
				.setLane(GrpcVariantLane.VARIANT_LANE_ANALYZED)
				.setTerm("unlisted")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(10)
				.setLane(GrpcVariantLane.VARIANT_LANE_FRAGMENT)
				.setTerm("wome")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(11)
				.setLane(GrpcVariantLane.VARIANT_LANE_SURFACE_FORM)
				.setTerm("unused")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(12)
				.setLane(GrpcVariantLane.VARIANT_LANE_ANALYZED)
				.setTerm("women")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_STEM)
				.setUnchanged(true))
			.addVariants(GrpcWordVariant.newBuilder()
				.setPart(71)
				.setLane(GrpcVariantLane.VARIANT_LANE_FRAGMENT)
				.setTerm("wear")
				.setFrom(GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD))
			.addExpansions(GrpcTermExpansion.newBuilder()
				.setPart(30)
				.setTerm("womens")
				.setKind(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_PREFIX)
				.setDistance(31)
				.setDocuments(3_000_000_103L)
				.addPlaces(42)
				.addPlaces(43)
				.setFate(GrpcTermFate.TERM_FATE_KEPT)
				.setLift(GrpcTermLift.newBuilder().setOwners(3_000_000_201L).setCharge(3_000_000_202L))
				.setVariant(3))
			.addExpansions(GrpcTermExpansion.newBuilder()
				.setPart(73)
				.setTerm("wore")
				.setKind(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_FUZZY)
				.setDistance(74)
				.setDocuments(3_000_000_104L)
				.addPlaces(42)
				.addPlaces(43)
				.setFate(GrpcTermFate.TERM_FATE_CUT_BY_BUDGET)
				.setLift(GrpcTermLift.getDefaultInstance())
				.setVariant(4))
			.addCap(GrpcCapOutcome.newBuilder()
				.setPart(34)
				.setLeg(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_PREFIX)
				.setKept(35)
				.setDropped(36)
				.setLimit(37))
			.addCap(GrpcCapOutcome.newBuilder()
				.setPart(80)
				.setLeg(GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_FUZZY)
				.setKept(81)
				.setDropped(82)
				.setLimit(83))
			.build();
	}

	/**
	 * Builds the sparse expected payload with only the fields of the untranslated search.
	 *
	 * @return the protobuf message with all search optionals unset
	 */
	@Nonnull
	private static GrpcTextMatchingExplanation expectedSparseTextMatchingMessage() {
		return GrpcTextMatchingExplanation.newBuilder()
			.addSearches(GrpcTextSearch.newBuilder()
				.setSource(1)
				.setPath("filterBy › textMatches[1]")
				.setText("amber")
				.setNegated(false)
				.setOutcome(GrpcSearchOutcome.SEARCH_OUTCOME_NOT_TRANSLATED))
			.build();
	}

	/**
	 * Pairs the Java samples with independently authored protobuf messages.
	 *
	 * @return the complete and sparse expectations labeled for the test output
	 */
	@Nonnull
	private static Stream<Arguments> textMatchingWireExpectations() {
		return Stream.of(
			Arguments.of("complete", TextMatchingExplanationSamples.complete(), expectedCompleteTextMatchingMessage()),
			Arguments.of("sparse", TextMatchingExplanationSamples.sparse(), expectedSparseTextMatchingMessage())
		);
	}

	/**
	 * Supplies records covering distinct values, absent fields and explicitly set wire defaults.
	 *
	 * @return sample records with labels for the parameterized test
	 */
	@Nonnull
	private static Stream<Arguments> textMatchingSamples() {
		return Stream.of(
			Arguments.of("complete", TextMatchingExplanationSamples.complete()),
			Arguments.of("sparse", TextMatchingExplanationSamples.sparse()),
			Arguments.of("sparse with preparation", TextMatchingExplanationSamples.sparseWithPreparation()),
			Arguments.of("zeroes", TextMatchingExplanationSamples.zeroes())
		);
	}

	/**
	 * Supplies a check for each constant of all eleven enum types introduced on the wire.
	 *
	 * @return checks labeled with the Java enum type and constant
	 */
	@Nonnull
	private static Stream<Arguments> textMatchingEnumConstants() {
		return Stream.of(
			textMatchingEnumConstants(
				SearchOutcome.values(), EvitaEnumConverter::toGrpcSearchOutcome, EvitaEnumConverter::toSearchOutcome
			),
			textMatchingEnumConstants(
				EmptyReason.values(), EvitaEnumConverter::toGrpcEmptyReason, EvitaEnumConverter::toEmptyReason
			),
			textMatchingEnumConstants(
				SkipReason.values(), EvitaEnumConverter::toGrpcSkipReason, EvitaEnumConverter::toSkipReason
			),
			textMatchingEnumConstants(
				WordOutcome.values(), EvitaEnumConverter::toGrpcWordOutcome, EvitaEnumConverter::toWordOutcome
			),
			textMatchingEnumConstants(
				VariantLane.values(), EvitaEnumConverter::toGrpcVariantLane, EvitaEnumConverter::toVariantLane
			),
			textMatchingEnumConstants(
				TermFate.values(), EvitaEnumConverter::toGrpcTermFate, EvitaEnumConverter::toTermFate
			),
			textMatchingEnumConstants(
				BudgetUnit.values(), EvitaEnumConverter::toGrpcBudgetUnit, EvitaEnumConverter::toBudgetUnit
			),
			textMatchingEnumConstants(
				BudgetStop.values(), EvitaEnumConverter::toGrpcBudgetStop, EvitaEnumConverter::toBudgetStop
			),
			textMatchingEnumConstants(
				FulltextFieldKind.values(), EvitaEnumConverter::toGrpcFulltextFieldKind,
				EvitaEnumConverter::toFulltextFieldKind
			),
			textMatchingEnumConstants(
				FulltextTermExactness.values(), EvitaEnumConverter::toGrpcFulltextTermExactness,
				EvitaEnumConverter::toFulltextTermExactness
			),
			textMatchingEnumConstants(
				FulltextVariantOrigin.values(), EvitaEnumConverter::toGrpcFulltextVariantOrigin,
				EvitaEnumConverter::toFulltextVariantOrigin
			)
		).flatMap(Function.identity());
	}

	/**
	 * Builds a round-trip and descriptor check for each Java constant of one enum type.
	 *
	 * @param values Java enum constants in declaration order
	 * @param write conversion to the protobuf constant
	 * @param read conversion from the protobuf constant
	 * @param <E> Java enum type
	 * @param <G> protobuf enum type
	 * @return checks for all supplied constants
	 */
	@Nonnull
	private static <E extends Enum<E>, G extends ProtocolMessageEnum> Stream<Arguments> textMatchingEnumConstants(
		@Nonnull E[] values, @Nonnull Function<E, G> write, @Nonnull Function<G, E> read
	) {
		return Arrays.stream(values).map(value -> Arguments.of(
			value.getDeclaringClass().getSimpleName() + "." + value.name(),
			(Executable) () -> {
				final G grpc = write.apply(value);
				assertEquals(value, read.apply(grpc));
				assertEquals(value.ordinal(), grpc.getNumber());
				assertTrue(grpc.getValueDescriptor().getName().endsWith("_" + value.name()));
				assertEquals(values.length, grpc.getDescriptorForType().getValues().size());
			}
		));
	}

	/**
	 * Supplies wire enum fields populated with a number unknown to this client.
	 *
	 * @return reading operations for the eleven unknown values
	 */
	@Nonnull
	private static Stream<Arguments> unknownTextMatchingEnumValues() {
		return Stream.of(
			Arguments.of("SearchOutcome", (Executable) () -> toSearchOutcome(
				GrpcTextSearch.newBuilder().setOutcomeValue(99).build().getOutcome()
			)),
			Arguments.of("EmptyReason", (Executable) () -> toEmptyReason(
				GrpcTextSearch.newBuilder().setEmptyReasonValue(99).build().getEmptyReason()
			)),
			Arguments.of("SkipReason", (Executable) () -> toSkipReason(
				GrpcSearchPlace.newBuilder().setSkippedValue(99).build().getSkipped()
			)),
			Arguments.of("WordOutcome", (Executable) () -> toWordOutcome(
				GrpcWordInGroup.newBuilder().addOutcomesValue(99).build().getOutcomes(0)
			)),
			Arguments.of("VariantLane", (Executable) () -> toVariantLane(
				GrpcWordVariant.newBuilder().setLaneValue(99).build().getLane()
			)),
			Arguments.of("TermFate", (Executable) () -> toTermFate(
				GrpcTermExpansion.newBuilder().setFateValue(99).build().getFate()
			)),
			Arguments.of("BudgetUnit", (Executable) () -> toBudgetUnit(
				GrpcBudgetPass.newBuilder().setUnitValue(99).build().getUnit()
			)),
			Arguments.of("BudgetStop", (Executable) () -> toBudgetStop(
				GrpcBudgetPass.newBuilder().setStopValue(99).build().getStop()
			)),
			Arguments.of("FulltextFieldKind", (Executable) () -> toFulltextFieldKind(
				GrpcSearchPlace.newBuilder().setKindValue(99).build().getKind()
			)),
			Arguments.of("FulltextTermExactness", (Executable) () -> toFulltextTermExactness(
				GrpcTermExpansion.newBuilder().setKindValue(99).build().getKind()
			)),
			Arguments.of("FulltextVariantOrigin", (Executable) () -> toFulltextVariantOrigin(
				GrpcWordVariant.newBuilder().setFromValue(99).build().getFrom()
			))
		);
	}

	/**
	 * Compares a Java record's ordered fields, list types and nullability with its protobuf descriptor.
	 *
	 * @param recordType the Java record being mapped
	 * @param descriptor the corresponding protobuf message
	 */
	private static void assertTextMatchingRecordDescriptor(
		@Nonnull Class<?> recordType, @Nonnull Descriptor descriptor
	) {
		final RecordComponent[] components = recordType.getRecordComponents();
		final List<FieldDescriptor> fields = descriptor.getFields().stream()
			.sorted(Comparator.comparingInt(FieldDescriptor::getNumber))
			.toList();
		assertEquals(
			Arrays.stream(components).map(RecordComponent::getName).toList(),
			fields.stream().map(FieldDescriptor::getName).toList(),
			descriptor.getFullName()
		);
		for (int i = 0; i < components.length; i++) {
			final RecordComponent component = components[i];
			final FieldDescriptor field = fields.get(i);
			assertEquals(List.class.equals(component.getType()), field.isRepeated(), field.getFullName());
			assertEquals(component.isAnnotationPresent(Nullable.class), field.hasPresence(), field.getFullName());
			assertEquals(i + 1, field.getNumber(), field.getFullName());
		}
	}

	/**
	 * Checks both converter directions and protobuf byte serialization for a sample.
	 *
	 * @param label sample name for the test output
	 * @param record embedded text-matching record
	 * @throws InvalidProtocolBufferException when protobuf cannot parse its serialized message
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textMatchingSamples")
	@DisplayName("Round-trips the record and the serialized protobuf message")
	void shouldRoundTripTextMatchingSamples(
		@Nonnull String label, @Nonnull TextMatchingExplanation record
	) throws InvalidProtocolBufferException {
		final GrpcTextMatchingExplanation grpc = toGrpcTextMatchingExplanation(record);
		assertEquals(record, toTextMatchingExplanation(grpc), label);
		assertEquals(record, toTextMatchingExplanation(GrpcTextMatchingExplanation.parseFrom(grpc.toByteArray())),
			label);
	}

	/**
	 * Checks the written protobuf fields against their literal wire values.
	 *
	 * @param label sample name for the test output
	 * @param record Java sample to write
	 * @param wire independently constructed expected message
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textMatchingWireExpectations")
	@DisplayName("Writes the values under the expected protobuf fields")
	void shouldWriteLiteralTextMatchingMessage(
		@Nonnull String label, @Nonnull TextMatchingExplanation record, @Nonnull GrpcTextMatchingExplanation wire
	) {
		assertEquals(wire, toGrpcTextMatchingExplanation(record), label);
	}

	/**
	 * Checks restoration from a message whose fields were populated independently of the converter.
	 *
	 * @param label sample name for the test output
	 * @param record expected Java record
	 * @param wire literal protobuf message to read
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textMatchingWireExpectations")
	@DisplayName("Reads the record from independently populated protobuf fields")
	void shouldReadLiteralTextMatchingMessage(
		@Nonnull String label, @Nonnull TextMatchingExplanation record, @Nonnull GrpcTextMatchingExplanation wire
	) {
		assertEquals(record, toTextMatchingExplanation(wire), label);
	}

	/** Checks every nullable component can be absent and that a present lift may have neither count. */
	@Test
	@DisplayName("Preserves absent fields and a lift with no measured counts")
	void shouldKeepTextMatchingFieldsAbsentWhenSparse() {
		final GrpcTextMatchingExplanation grpc =
			toGrpcTextMatchingExplanation(TextMatchingExplanationSamples.sparseWithPreparation());
		final GrpcTextSearch preparedSearch = grpc.getSearches(0);
		final GrpcTextSearch untranslatedSearch = grpc.getSearches(1);
		final GrpcSearchPreparation preparation = preparedSearch.getPreparation();
		final GrpcWordInGroup ownWord = preparation.getWords(0).getGroups(0);
		final GrpcWordInGroup composedWord = preparation.getWords(0).getGroups(1);
		assertFalse(untranslatedSearch.hasLocale());
		assertFalse(untranslatedSearch.hasScope());
		assertFalse(untranslatedSearch.hasEmptyReason());
		assertFalse(untranslatedSearch.hasPreparation());
		assertFalse(preparation.getGroups(0).hasThrough());
		assertFalse(preparation.getGroups(0).hasTargetScope());
		assertFalse(preparation.getPlaces(0).hasReference());
		assertFalse(preparation.getPlaces(0).hasSkipped());
		assertFalse(ownWord.getVariants(0).hasFrom());
		assertFalse(ownWord.getVariants(0).hasUnchanged());
		assertFalse(ownWord.getExpansions(0).hasLift());
		assertTrue(composedWord.getExpansions(0).hasLift());
		final GrpcTermLift lift = composedWord.getExpansions(0).getLift();
		assertFalse(lift.hasOwners());
		assertFalse(lift.hasCharge());
		assertFalse(preparation.getBudget(0).hasFirstCut());
		assertFalse(preparation.getBudget(0).hasLifting());
	}

	/** Checks that zero, false, empty strings and ordinal-zero enums retain explicit presence. */
	@Test
	@DisplayName("Preserves presence when nullable fields carry the proto3 defaults")
	void shouldKeepNullableTextMatchingFieldsPresentAtWireDefaults() {
		final GrpcTextMatchingExplanation grpc = toGrpcTextMatchingExplanation(TextMatchingExplanationSamples.zeroes());
		final GrpcTextSearch preparedSearch = grpc.getSearches(0);
		final GrpcTextSearch emptySearch = grpc.getSearches(1);
		final GrpcSearchPreparation preparation = preparedSearch.getPreparation();
		final GrpcWordInGroup composedWord = preparation.getWords(1).getGroups(0);
		assertTrue(preparedSearch.hasLocale());
		assertTrue(preparedSearch.hasScope());
		assertTrue(emptySearch.hasEmptyReason());
		assertTrue(preparedSearch.hasPreparation());
		assertTrue(preparation.getGroups(1).hasThrough());
		assertTrue(preparation.getGroups(1).hasTargetScope());
		assertTrue(preparation.getPlaces(2).hasReference());
		assertTrue(preparation.getPlaces(2).hasSkipped());
		assertTrue(composedWord.getVariants(3).hasFrom());
		assertTrue(composedWord.getVariants(3).hasUnchanged());
		assertTrue(composedWord.getExpansions(0).hasLift());
		final GrpcTermLift lift = composedWord.getExpansions(0).getLift();
		assertTrue(lift.hasOwners());
		assertTrue(lift.hasCharge());
		assertTrue(preparation.getBudget(0).hasFirstCut());
		assertTrue(preparation.getBudget(0).hasLifting());
	}

	/** Guards the field mapping for the root and every nested record against drift. */
	@Test
	@DisplayName("Matches the Java record structure, component order and presence")
	void shouldMatchTheTextMatchingRecordSchema() {
		final Descriptor root = GrpcTextMatchingExplanation.getDescriptor();
		assertTextMatchingRecordDescriptor(TextMatchingExplanation.class, root);
		final List<Class<?>> nestedRecords = Arrays.stream(TextMatchingExplanation.class.getDeclaredClasses())
			.filter(Class::isRecord)
			.toList();
		assertEquals(nestedRecords.size(), root.getNestedTypes().size());
		for (final Class<?> nestedRecord : nestedRecords) {
			final Descriptor nestedMessage = root.findNestedTypeByName("Grpc" + nestedRecord.getSimpleName());
			assertNotNull(nestedMessage, nestedRecord.getSimpleName());
			assertTextMatchingRecordDescriptor(nestedRecord, nestedMessage);
		}
	}

	/**
	 * Runs both directions for one Java enum constant and checks the corresponding descriptor.
	 *
	 * @param label enum type and constant for the test output
	 * @param check round-trip and descriptor assertions for that constant
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("textMatchingEnumConstants")
	@DisplayName("Round-trips every enum constant and preserves its wire number")
	void shouldRoundTripTextMatchingEnumConstants(@Nonnull String label, @Nonnull Executable check) throws Throwable {
		check.execute();
	}

	/**
	 * Verifies the reading method refuses the unknown value provided by protobuf.
	 *
	 * @param label enum type for the test output
	 * @param read conversion of the unknown enum value
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownTextMatchingEnumValues")
	@DisplayName("Refuses unknown numbers for each text-matching enum")
	void shouldRejectUnknownTextMatchingEnumValues(@Nonnull String label, @Nonnull Executable read) {
		assertThrows(EvitaInvalidUsageException.class, read, label);
	}
}
