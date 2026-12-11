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
import com.google.protobuf.TextFormat;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.builders.query.extraResults.GrpcQueryTelemetryBuilder;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaValue;
import io.evitadb.externalApi.grpc.generated.GrpcExtraResults;
import io.evitadb.externalApi.grpc.generated.GrpcFulltextFieldKind;
import io.evitadb.externalApi.grpc.generated.GrpcFulltextTermExactness;
import io.evitadb.externalApi.grpc.generated.GrpcQueryTelemetry;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.*;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.GrpcRankingAttributePosition.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.OVERALL;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;
import static io.evitadb.externalApi.grpc.requestResponse.RankingExplanationConverter.toGrpcRankingExplanation;
import static io.evitadb.externalApi.grpc.requestResponse.RankingExplanationConverter.toRankingExplanation;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the contents and presence of ranking telemetry at the protobuf boundary. */
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Ranking explanation gRPC conversion")
class RankingExplanationConverterTest {
	/** Wire fixture written independently from the Java fixture so inverse field swaps cannot cancel out. */
	private static final String COMPLETE_WIRE = """
		segments {
		  segment: 3
		  filter: "entityHaving(attributeEquals('active',true))"
		  orderBy: "orderBy(relevanceText())"
		  limit: 28
		  reached: true
		  firstPosition: 15
		  entitiesTaken: 14
		  complete: true
		  orderings: [5, 6]
		}
		segments { segment: 4 orderBy: "orderBy(attributeNatural('code'))" }
		orderings {
		  ordering: 5
		  path: "orderBy › segments › segment[3] › orderBy › relevanceText"
		  status: RANKING_ORDERING_STATUS_RANKED
		  segment: 3
		  sources: [7, 9]
		  steps {
		    kind: RANKING_STEP_KIND_TEXT
		    entitiesIn: 76
		    entitiesOut: 52
		    policy {
		      otherPlacesShare { valueString: "0.1250" }
		      referenceTargetFactor { valueString: "0.250" }
		      places {
		        source: 7
		        place: 17
		        through: "category"
		        kind: FULLTEXT_FIELD_KIND_REFERENCE_ATTRIBUTE
		        reference: "tag"
		        name: "title"
		        weight { valueString: "1.7500" }
		        weightFrom: RANKING_WEIGHT_ORIGIN_QUERY
		      }
		      places {
		        source: 9
		        place: 18
		        kind: FULLTEXT_FIELD_KIND_ASSOCIATED_DATA
		        name: "body"
		        weightFrom: RANKING_WEIGHT_ORIGIN_SCHEMA
		      }
		    }
		  }
		  steps { kind: RANKING_STEP_KIND_TEXT }
		}
		orderings { ordering: 6 path: "orderBy › relevanceText" status: RANKING_ORDERING_STATUS_NO_TEXT_SOURCE }
		entities {
		  primaryKey: 81
		  position: 15
		  segment: 3
		  ordering: 5
		  text {
		    rank: 6
		    quality {
		      wordsMatched: 4
		      wordsAsked: 6
		      typoDistance: 1
		      inexactWords: 2
		      sources: [7, 9]
		      words {
		        word: 11
		        text: "quarz"
		        kind: FULLTEXT_TERM_EXACTNESS_FUZZY
		        distance: 1
		      }
		      words {
		        word: 12
		        text: "sand"
		        kind: FULLTEXT_TERM_EXACTNESS_PREFIX
		        distance: 0
		      }
		    }
		    strength {
		      total { valueString: "16.27500" }
		      best { valueString: "16.2500" }
		      others { valueString: "0.200" }
		      sources {
		        sources: [7, 9]
		        strength { valueString: "16.2500" }
		        best: true
		        beforeReferenceFactor { valueString: "65.0000" }
		        maskedOut: false
		        places {
		          place: 17
		          raw: 39
		          weight { valueString: "1.7500" }
		          units { valueString: "64.7500" }
		          saturated: true
		          terms {
		            word: 11
		            term: "quartz"
		            impact: 29
		            winner: true
		          }
		          terms {
		            word: 11
		            term: "quarze"
		            impact: 23
		          }
		        }
		        places {
		          place: 18
		          raw: 10
		          units { valueString: "0.2500" }
		        }
		      }
		      sources {
		        sources: [13]
		        strength { valueString: "0.200" }
		        maskedOut: true
		      }
		    }
		  }
		}
		entities {
		  primaryKey: 82
		  position: 16
		  segment: 4
		  attribute {
		    name: "code"
		    position: 4
		    value { evitaValue { type: LONG longValue: 3000000007 } }
		  }
		}
		""";

	/** Builds records independently of the protobuf fixture and fills every component at least once. */
	@Nonnull
	private static RankingExplanation complete() {
		final TextPolicy policy = new TextPolicy(new BigDecimal("0.1250"), new BigDecimal("0.250"), List.of(
			new PolicyPlace(7, 17, "category", FulltextFieldKind.REFERENCE_ATTRIBUTE, "tag", "title",
				new BigDecimal("1.7500"), WeightOrigin.QUERY),
			new PolicyPlace(9, 18, null, FulltextFieldKind.ASSOCIATED_DATA, null, "body", null, WeightOrigin.SCHEMA)
		));
		final TextQuality quality = new TextQuality(4, 6, 1, 2, List.of(7, 9), List.of(
			new WordMatch(11, "quarz", FulltextTermExactness.FUZZY, 1),
			new WordMatch(12, "sand", FulltextTermExactness.PREFIX, 0)
		));
		final TextStrength strength = new TextStrength(
			new BigDecimal("16.27500"), new BigDecimal("16.2500"), new BigDecimal("0.200"),
			List.of(
				new SourceStrength(List.of(7, 9), new BigDecimal("16.2500"), true, new BigDecimal("65.0000"), false,
					List.of(
						new PlaceStrength(17, 39, new BigDecimal("1.7500"), new BigDecimal("64.7500"), true, List.of(
							new PlaceTerm(11, "quartz", 29, true), new PlaceTerm(11, "quarze", 23, false)
						)),
						new PlaceStrength(18, 10, null, new BigDecimal("0.2500"), false, List.of())
					)),
				new SourceStrength(List.of(13), new BigDecimal("0.200"), false, null, true, List.of())
			)
		);
		return new RankingExplanation(
			List.of(
				new RankingSegment(3, "entityHaving(attributeEquals('active',true))", "orderBy(relevanceText())",
					28, true, 15, 14, true, List.of(5, 6)),
				new RankingSegment(4, null, "orderBy(attributeNatural('code'))",
					null, false, null, null, null, List.of())
			),
			List.of(
				new RankingOrdering(5, "orderBy › segments › segment[3] › orderBy › relevanceText",
					OrderingStatus.RANKED, 3, List.of(7, 9),
					List.of(
						new RankingStep(StepKind.TEXT, 76, 52, policy),
						new RankingStep(StepKind.TEXT, null, null, null)
					)),
				new RankingOrdering(6, "orderBy › relevanceText", OrderingStatus.NO_TEXT_SOURCE, null, List.of(),
					List.of())
			),
			List.of(
				new RankingEntity(81, 15, 3, 5, null, new TextRank(6, quality, strength)),
				new RankingEntity(82, 16, 4, null, new AttributePosition("code", 4, 3_000_000_007L), null)
			)
		);
	}

	/** Exercises nullable fields with absent values or their protobuf defaults explicitly present. */
	@Nonnull
	private static RankingExplanation presenceSample(boolean withDefaults) {
		final Integer number = withDefaults ? 0 : null;
		final String label = withDefaults ? "" : null;
		final Boolean complete = withDefaults ? false : null;
		final BigDecimal decimal = withDefaults ? new BigDecimal("0.0000") : null;
		final TextPolicy policy = new TextPolicy(BigDecimal.ONE, BigDecimal.TEN, List.of(
			new PolicyPlace(0, number, label, FulltextFieldKind.ATTRIBUTE, label, "title", decimal, WeightOrigin.SCHEMA)
		));
		final TextQuality quality = new TextQuality(1, number, 0, 0, List.of(), List.of(
			new WordMatch(0, "quartz", withDefaults ? FulltextTermExactness.EXACT : null, number)
		));
		final TextStrength strength = new TextStrength(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(
			new SourceStrength(List.of(), BigDecimal.ZERO, false, decimal, false, List.of(
				new PlaceStrength(number, 0, decimal, BigDecimal.ZERO, false, List.of())
			))
		));
		return new RankingExplanation(
			List.of(
				new RankingSegment(0, label, "orderBy()", number, withDefaults, number, number, complete, List.of())
			),
			List.of(new RankingOrdering(0, "orderBy", OrderingStatus.NO_CANDIDATES, number, List.of(), List.of(
				new RankingStep(StepKind.TEXT, number, number, policy), new RankingStep(StepKind.TEXT, null, null, null)
			))),
			List.of(
				new RankingEntity(51, 1, number, number, null, new TextRank(0, quality, strength)),
				new RankingEntity(52, 2, number, null, new AttributePosition("code", 0, number), null)
			)
		);
	}

	/** Decodes the protobuf fixture independently of the write converter. */
	@Nonnull
	private static GrpcRankingExplanation completeWire() throws TextFormat.ParseException {
		final GrpcRankingExplanation.Builder builder = GrpcRankingExplanation.newBuilder();
		TextFormat.getParser().merge(COMPLETE_WIRE, builder);
		return builder.build();
	}

	/** Asserts one component per field and compares the wire order, repetition and explicit presence. */
	private static void assertRecordMapping(@Nonnull Class<?> record, @Nonnull Descriptor descriptor) {
		final RecordComponent[] components = record.getRecordComponents();
		final List<FieldDescriptor> fields = descriptor.getFields();
		assertEquals(components.length, fields.size(), record.getSimpleName());
		for (int index = 0; index < components.length; index++) {
			final RecordComponent component = components[index];
			final FieldDescriptor field = fields.get(index);
			final String name = record.getSimpleName() + "." + component.getName();
			assertEquals(component.getName(), field.getName(), name);
			assertEquals(index + 1, field.getNumber(), name);
			assertEquals(component.getType() == List.class, field.isRepeated(), name);
			assertEquals(component.isAnnotationPresent(Nullable.class), field.hasOptionalKeyword(), name);
		}
	}

	/** Exercises independent mappings and both directions across serialized bytes. */
	@Nested
	@DisplayName("Records and wire presence")
	class Records {
		/** Supplies the sorter's comparison keys, including dates outside the Timestamp range. */
		@Nonnull
		private static Stream<Serializable> comparisonValues() {
			return Stream.of(
				"quartz", (byte) -12, (short) -1234, -123_456, 9_007_199_254_740_993L, false, 'Q',
				LocalDate.MIN, LocalDate.MAX, LocalDate.of(9999, 12, 31), LocalDate.of(10_000, 1, 1),
				UUID.fromString("6d3e2dd2-74dc-4141-86b1-d97633b131e0")
			);
		}

		/** A writer that swaps values or drops entries disagrees with the independent protobuf fixture. */
		@Test
		@DisplayName("Writes every component to its designated field")
		void shouldWriteCompleteRecord() throws Exception {
			assertEquals(completeWire(), toGrpcRankingExplanation(complete()));
		}

		/** A reader that swaps values or drops entries disagrees with the independent Java fixture. */
		@Test
		@DisplayName("Restores every component from its designated field")
		void shouldReadCompleteRecord() throws Exception {
			final GrpcRankingExplanation wire = GrpcRankingExplanation.parseFrom(completeWire().toByteArray());
			assertEquals(complete(), toRankingExplanation(wire));
		}

		/** Explicit zero, false and empty values survive, and absent fields stay absent. */
		@ParameterizedTest(name = "Defaults present = {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Preserves absent fields and explicitly present defaults")
		void shouldPreserveNullableComponents(boolean withDefaults) throws Exception {
			final RankingExplanation record = presenceSample(withDefaults);
			final byte[] wire = toGrpcRankingExplanation(record).toByteArray();
			assertEquals(record, toRankingExplanation(GrpcRankingExplanation.parseFrom(wire)));
		}

		/** Keeps the Java type and value of each supported comparison key across the protobuf wire. */
		@ParameterizedTest(name = "{index}: {0}")
		@MethodSource("comparisonValues")
		@DisplayName("Preserves attribute comparison key types and values")
		void shouldPreserveAttributeComparisonValue(@Nonnull Serializable expected) throws Exception {
			final RankingExplanation record = new RankingExplanation(
				List.of(), List.of(),
				List.of(new RankingEntity(1, 1, null, null, new AttributePosition("code", 1, expected), null))
			);
			final byte[] bytes = toGrpcRankingExplanation(record).toByteArray();
			final RankingExplanation decoded = toRankingExplanation(GrpcRankingExplanation.parseFrom(bytes));
			final Serializable actual = decoded.entities().getFirst().attribute().value();
			assertNotNull(actual);
			assertEquals(expected.getClass(), actual.getClass());
			assertEquals(expected, actual);
		}

		/** A local date retains its precise value at and beyond the standard Timestamp boundaries. */
		@ParameterizedTest
		@ValueSource(strings = {"0001-01-01", "1970-01-01", "9999-12-31", "-10000-01-01", "+10000-01-01"})
		@DisplayName("Preserves the epoch day of an attribute comparison date")
		void shouldPreserveExactLocalDate(@Nonnull String isoDate) throws Exception {
			final LocalDate date = LocalDate.parse(isoDate);
			final RankingExplanation record = new RankingExplanation(
				List.of(), List.of(),
				List.of(new RankingEntity(1, 1, null, null, new AttributePosition("releaseDate", 1, date), null))
			);
			final GrpcRankingExplanation wire =
				GrpcRankingExplanation.parseFrom(toGrpcRankingExplanation(record).toByteArray());
			final GrpcRankingAttributeValue value = wire.getEntities(0).getAttribute().getValue();
			assertTrue(value.hasLocalDateEpochDay());
			assertEquals(date.toEpochDay(), value.getLocalDateEpochDay());
			assertEquals(record, toRankingExplanation(wire));
		}

		/** Supplies present comparison values that the receiving side cannot restore to a stored key. */
		@Nonnull
		private static Stream<Arguments> malformedComparisonValues() {
			return Stream.of(
				Arguments.of("value type unknown to this client", GrpcRankingAttributeValue.newBuilder()
					.setEvitaValue(GrpcEvitaValue.newBuilder().setTypeValue(9999)).build()),
				Arguments.of("epoch day outside the LocalDate range", GrpcRankingAttributeValue.newBuilder()
					.setLocalDateEpochDay(Long.MAX_VALUE).build()),
				Arguments.of("no representation set", GrpcRankingAttributeValue.getDefaultInstance())
			);
		}

		/** A peer value without a known representation fails as invalid usage, like an unknown ranking enum. */
		@ParameterizedTest(name = "{0}")
		@MethodSource("malformedComparisonValues")
		@DisplayName("Rejects a comparison value without a known representation")
		void shouldRejectMalformedRemoteComparisonValue(
			@Nonnull String label, @Nonnull GrpcRankingAttributeValue value
		) {
			final GrpcRankingExplanation message = GrpcRankingExplanation.newBuilder()
				.addEntities(GrpcRankingEntity.newBuilder().setPrimaryKey(1).setPosition(1).setAttribute(
					GrpcRankingAttributePosition.newBuilder().setName("code").setPosition(1).setValue(value)))
				.build();

			assertThrows(EvitaInvalidUsageException.class, () -> toRankingExplanation(message), label);
		}

		/** Every public component and nested record has a counterpart in the wire schema. */
		@Test
		@DisplayName("Keeps the schema aligned with the record declarations")
		void shouldMapEveryRecordComponent() {
			final Descriptor root = GrpcRankingExplanation.getDescriptor();
			assertRecordMapping(RankingExplanation.class, root);
			final List<Class<?>> nestedRecords = Arrays.stream(RankingExplanation.class.getDeclaredClasses())
				.filter(type -> type.isRecord() && Modifier.isPublic(type.getModifiers())).toList();
			assertEquals(nestedRecords.size(), root.getNestedTypes().size());
			for (final Class<?> nested : nestedRecords) {
				final String javaName = nested.getSimpleName();
				final String protoName = (javaName.startsWith("Ranking") ? "Grpc" : "GrpcRanking") + javaName;
				final Descriptor message = root.findNestedTypeByName(protoName);
				assertNotNull(message, protoName);
				assertRecordMapping(nested, message);
			}
		}
	}

	/** Exercises concrete values as well as future unknown values on the response wire. */
	@Nested
	@DisplayName("Ranking enums")
	class Enums {
		/** The step kind retains its wire number and maps back to the same selection. */
		@ParameterizedTest
		@EnumSource(StepKind.class)
		@DisplayName("Maps each step kind")
		void shouldMapStepKind(@Nonnull StepKind value) {
			final GrpcRankingStepKind wire = toGrpcRankingStepKind(value);
			assertEquals("RANKING_STEP_KIND_" + value.name(), wire.name());
			assertEquals(value.ordinal() + 1, wire.getNumber());
			assertEquals(value, toRankingStepKind(wire));
		}

		/** Each ordering outcome retains its wire number and meaning. */
		@ParameterizedTest
		@EnumSource(OrderingStatus.class)
		@DisplayName("Maps each ordering status")
		void shouldMapOrderingStatus(@Nonnull OrderingStatus value) {
			final GrpcRankingOrderingStatus wire = toGrpcRankingOrderingStatus(value);
			assertEquals("RANKING_ORDERING_STATUS_" + value.name(), wire.name());
			assertEquals(value.ordinal() + 1, wire.getNumber());
			assertEquals(value, toRankingOrderingStatus(wire));
		}

		/** Effective weight origins retain their wire numbers and meanings. */
		@ParameterizedTest
		@EnumSource(WeightOrigin.class)
		@DisplayName("Maps each weight origin")
		void shouldMapWeightOrigin(@Nonnull WeightOrigin value) {
			final GrpcRankingWeightOrigin wire = toGrpcRankingWeightOrigin(value);
			assertEquals("RANKING_WEIGHT_ORIGIN_" + value.name(), wire.name());
			assertEquals(value.ordinal() + 1, wire.getNumber());
			assertEquals(value, toRankingWeightOrigin(wire));
		}

		/** The ranking policy uses the existing field kind mapping. */
		@ParameterizedTest
		@EnumSource(FulltextFieldKind.class)
		@DisplayName("Maps each shared field kind")
		void shouldMapFieldKind(@Nonnull FulltextFieldKind value) {
			final GrpcFulltextFieldKind wire = toGrpcFulltextFieldKind(value);
			assertEquals("FULLTEXT_FIELD_KIND_" + value.name(), wire.name());
			assertEquals(value, toFulltextFieldKind(wire));
		}

		/** Word evidence uses the existing match class mapping. */
		@ParameterizedTest
		@EnumSource(FulltextTermExactness.class)
		@DisplayName("Maps each shared match class")
		void shouldMapTermExactness(@Nonnull FulltextTermExactness value) {
			final GrpcFulltextTermExactness wire = toGrpcFulltextTermExactness(value);
			assertEquals("FULLTEXT_TERM_EXACTNESS_" + value.name(), wire.name());
			assertEquals(value, toFulltextTermExactness(wire));
		}

		/** Zero is the declared unknown for the three new enums. Unassigned numeric values are also rejected. */
		@ParameterizedTest(name = "Wire value {0}")
		@ValueSource(ints = {0, 99})
		@DisplayName("Rejects unknown values in ranking enums")
		void shouldRejectUnknownRankingEnums(int unknown) {
			final GrpcRankingStep step = GrpcRankingStep.newBuilder().setKindValue(unknown).build();
			final GrpcRankingOrdering ordering = GrpcRankingOrdering.newBuilder().setStatusValue(unknown).build();
			final GrpcRankingPolicyPlace place =
				GrpcRankingPolicyPlace.newBuilder().setWeightFromValue(unknown).build();
			assertAll(
				() -> assertThrows(EvitaInvalidUsageException.class, () -> toRankingStepKind(step.getKind())),
				() -> assertThrows(EvitaInvalidUsageException.class,
					() -> toRankingOrderingStatus(ordering.getStatus())),
				() -> assertThrows(EvitaInvalidUsageException.class, () -> toRankingWeightOrigin(place.getWeightFrom()))
			);
		}

		/** The shared enums keep their established zero values and reject future numeric values. */
		@Test
		@DisplayName("Rejects unrecognized values in shared enums")
		void shouldRejectUnknownSharedEnums() {
			assertAll(
				() -> assertThrows(EvitaInvalidUsageException.class,
					() -> toFulltextFieldKind(GrpcRankingPolicyPlace.newBuilder().setKindValue(99).getKind())),
				() -> assertThrows(EvitaInvalidUsageException.class,
					() -> toFulltextTermExactness(GrpcRankingWordMatch.newBuilder().setKindValue(99).getKind()))
			);
		}
	}

	/** Checks presence on the server and through the public response converter used by the client. */
	@Nested
	@DisplayName("Query telemetry transport")
	class Telemetry {
		/** Both ends distinguish an existing empty report from a missing report. */
		@Test
		@DisplayName("Preserves a present empty ranking report on the sort step")
		void shouldRestoreEmptyRanking() throws Exception {
			final RankingExplanation empty = new RankingExplanation(List.of(), List.of(), List.of());
			final QueryTelemetry telemetry = new QueryTelemetry(OVERALL);
			telemetry.addStep(EXECUTION_SORT_AND_SLICE).recordRanking(empty).finish();
			final GrpcQueryTelemetry wire = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry.finish());
			assertFalse(wire.hasRanking());
			assertTrue(wire.getSteps(0).hasRanking());
			assertEquals(GrpcRankingExplanation.getDefaultInstance(), wire.getSteps(0).getRanking());
			final QueryTelemetry restored = restore(wire);
			assertNull(restored.getRanking());
			assertEquals(empty, restored.getSteps().getFirst().getRanking());
		}

		/** Legacy wire data can include a sort step without the ranking field. */
		@Test
		@DisplayName("Restores no ranking when older server data omits the field")
		void shouldRestoreNoRankingFromOlderServer() throws Exception {
			final GrpcQueryTelemetry legacy = GrpcQueryTelemetry.newBuilder()
				.setOperation(toGrpcQueryPhase(OVERALL))
				.addSteps(GrpcQueryTelemetry.newBuilder().setOperation(toGrpcQueryPhase(EXECUTION_SORT_AND_SLICE)))
				.build();
			final QueryTelemetry restored = restore(legacy);
			assertEquals(EXECUTION_SORT_AND_SLICE, restored.getSteps().getFirst().getOperation());
			assertNull(restored.getRanking());
			assertNull(restored.getSteps().getFirst().getRanking());
		}

		/** Sends the telemetry wire data through the Java client's extra result conversion. */
		@Nonnull
		private QueryTelemetry restore(@Nonnull GrpcQueryTelemetry telemetry) throws Exception {
			final GrpcExtraResults results = GrpcExtraResults.newBuilder().setQueryTelemetry(telemetry).build();
			final EvitaResponseExtraResult[] restored = ResponseConverter.toExtraResults(
				entity -> fail("Ranking telemetry does not fetch entities"),
				new EvitaRequest(query(collection("rankedPage")), OffsetDateTime.now(), Integer.class, null),
				GrpcExtraResults.parseFrom(results.toByteArray())
			);
			assertEquals(1, restored.length);
			return assertInstanceOf(QueryTelemetry.class, restored[0]);
		}
	}
}
