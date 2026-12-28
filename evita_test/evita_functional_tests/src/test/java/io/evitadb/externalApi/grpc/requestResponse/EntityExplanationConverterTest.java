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
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.builders.query.extraResults.GrpcQueryTelemetryBuilder;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation.*;
import io.evitadb.externalApi.grpc.generated.GrpcExtraResults;
import io.evitadb.externalApi.grpc.generated.GrpcQueryTelemetry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.OVERALL;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric.RECORDS_RETURNED;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.RANKED;
import static io.evitadb.externalApi.grpc.requestResponse.EntityExplanationConverter.toEntityExplanation;
import static io.evitadb.externalApi.grpc.requestResponse.EntityExplanationConverter.toGrpcEntityExplanation;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the named-key record and field presence at the gRPC boundary. */
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Entity explanation gRPC conversion")
class EntityExplanationConverterTest {
	/** Independent wire fixture uses distinct values so inverse field swaps cannot cancel out. */
	private static final String COMPLETE_WIRE = """
		entities {
		  primaryKey: -17
		  state: GRPC_ENTITY_EXPLANATION_ENTITY_STATE_IN_RESULT_OFF_PAGE
		  scope: SCOPE_LIVE
		  excludedBy { path: "filterBy › not › attributeEquals" constraint: "attributeEquals('hidden',true)" }
		  takenBy: 0
		  notTakenBy { segment: 2 reason: GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_LIMIT sortable: true }
		  notTakenBy { segment: 3 reason: GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_SORTABLE sortable: false }
		  notTakenBy { segment: 4 reason: GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_ASSESSED }
		  orderings {
		    ordering: 5 segment: 0 status: RANKING_ORDERING_STATUS_RANKED received: true candidate: true
		    rank: 7 position: 13
		    score { wordsMatched: 2 typoDistance: 3 inexactWords: 1 strength { valueString: "1e8" } }
		    takenBy: 1
		  }
		  orderings {
		    ordering: 6 segment: 2 status: RANKING_ORDERING_STATUS_RANKED handedOn: true
		    rank: 9 score { wordsMatched: 3 typoDistance: 6 inexactWords: 2 strength { valueString: "1.230000" } }
		    lastOnPage {
		      primaryKey: 11 rank: 8 position: 14
		      score { wordsMatched: 4 typoDistance: 5 inexactWords: 3 strength { valueString: "125.050" } }
		    }
		  }
		  orderings { ordering: 8 status: RANKING_ORDERING_STATUS_NOT_REACHED }
		  textSources {
		    path: "filterBy › or › textMatches[0]" text: "amber zircon"
		    status: GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_WORDS_MISSING
		    words { text: "amber" matchedAs: FULLTEXT_TERM_EXACTNESS_EXACT }
		    words {
		      word: 1 text: "zircon"
		      wouldHaveMatched {
		        part: 2 term: "zirconia" kind: FULLTEXT_TERM_EXACTNESS_FUZZY distance: 3 fate: TERM_FATE_CUT_BY_BUDGET
		      }
		      storedText {
		        place { kind: FULLTEXT_FIELD_KIND_REFERENCE_ATTRIBUTE reference: "photos" name: "caption"
		          composedThrough: "category" }
		        target: 0
		        terms: ["oak", "elm", "ash", "beech", "birch", "maple", "holly", "cedar", "yew", "pine",
		          "fir", "alder", "larch", "willow", "poplar", "hazel", "walnut", "aspen", "spruce", "chestnut"]
		        omittedTerms: 3
		      }
		      storedText { place { name: "title" } terms: ["amber"] }
		      omittedTargets { reference: "category" count: 4 }
		    }
		    outdatedPlaces { kind: FULLTEXT_FIELD_KIND_ASSOCIATED_DATA name: "legacy" }
		  }
		  textSources {
		    source: 1 path: "filterBy › or › textMatches[1]" text: "antique"
		    status: GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_MATCHES_NOTHING
		    emptyReason: EMPTY_REASON_NO_CURRENT_PLACE
		  }
		}
		entities {
		  primaryKey: 11 state: GRPC_ENTITY_EXPLANATION_ENTITY_STATE_ON_PAGE scope: SCOPE_ARCHIVED position: 7
		}
		entities { primaryKey: 99 state: GRPC_ENTITY_EXPLANATION_ENTITY_STATE_PRIMARY_KEY_ABSENT }
		""";

	/** Builds the Java expectation independently from the protobuf fixture. */
	@Nonnull
	private static EntityExplanation completeRecord() {
		final SourceWord missing = new SourceWord(
			1, "zircon", null,
			List.of(new CutTerm(2, "zirconia", FulltextTermExactness.FUZZY, 3, TermFate.CUT_BY_BUDGET)),
			List.of(
				new PlaceText(
					new TextPlace(FulltextFieldKind.REFERENCE_ATTRIBUTE, "photos", "caption", "category"), 0,
					List.of("oak", "elm", "ash", "beech", "birch", "maple", "holly", "cedar", "yew", "pine",
						"fir", "alder", "larch", "willow", "poplar", "hazel", "walnut", "aspen", "spruce", "chestnut"),
					3
				),
				new PlaceText(
					new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "title", null), null, List.of("amber"), 0
				)
			),
			List.of(new OmittedTargets("category", 4))
		);
		return new EntityExplanation(List.of(
			new ExplainedEntity(
				-17, EntityState.IN_RESULT_OFF_PAGE, Scope.LIVE, null,
				List.of(new ExcludingConstraint("filterBy › not › attributeEquals", "attributeEquals('hidden',true)")),
				0,
				List.of(
					new NotTakenBy(2, NotTakenReason.LIMIT, true),
					new NotTakenBy(3, NotTakenReason.NOT_SORTABLE, false),
					new NotTakenBy(4, NotTakenReason.NOT_ASSESSED, null)
				),
				List.of(
					new OrderingRank(5, 0, RANKED, true, true, false, 7, 13,
						new TextScore(2, 3, 1, new BigDecimal("1E+8")), 1, null),
					new OrderingRank(6, 2, RANKED, false, false, true, 9, null,
						new TextScore(3, 6, 2, new BigDecimal("1.230000")), null,
						new LastOnPage(11, 8, 14, new TextScore(4, 5, 3, new BigDecimal("125.050")))),
					new OrderingRank(8, null, RankingExplanation.OrderingStatus.NOT_REACHED, false, false, false,
						null, null, null, null, null)
				),
				List.of(
					new TextSource(0, "filterBy › or › textMatches[0]", "amber zircon",
						TextSourceStatus.WORDS_MISSING, null,
						List.of(
							new SourceWord(0, "amber", FulltextTermExactness.EXACT, List.of(), List.of(), List.of()),
							missing
						),
						List.of(new TextPlace(FulltextFieldKind.ASSOCIATED_DATA, null, "legacy", null))),
					new TextSource(1, "filterBy › or › textMatches[1]", "antique", TextSourceStatus.MATCHES_NOTHING,
						EmptyReason.NO_CURRENT_PLACE, List.of(), List.of())
				)
			),
			new ExplainedEntity(11, EntityState.ON_PAGE, Scope.ARCHIVED, 7, List.of(), null, List.of(), List.of(),
				List.of()),
			new ExplainedEntity(99, EntityState.PRIMARY_KEY_ABSENT, null, null, List.of(), null, List.of(), List.of(),
				List.of())
		));
	}

	/** Parses the independent wire fixture. */
	@Nonnull
	private static GrpcEntityExplanation completeWire() throws TextFormat.ParseException {
		final GrpcEntityExplanation.Builder builder = GrpcEntityExplanation.newBuilder();
		TextFormat.getParser().merge(COMPLETE_WIRE, builder);
		return builder.build();
	}

	/** Compares declared record component order, field numbers, cardinality and optional presence. */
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

	/** Checks both converters against independent fixtures. */
	@Nested
	@DisplayName("Records and wire presence")
	class Records {
		/** A writer that swaps values or drops entries disagrees with the independent protobuf fixture. */
		@Test
		@DisplayName("Writes every component and preserves optional presence")
		void shouldWriteCompleteRecord() throws Exception {
			assertEquals(completeWire(), toGrpcEntityExplanation(completeRecord()));
		}

		/** A reader that swaps values or drops entries disagrees with the independent Java fixture. */
		@Test
		@DisplayName("Restores every component and preserves optional absence")
		void shouldReadCompleteRecord() throws Exception {
			final GrpcEntityExplanation wire = GrpcEntityExplanation.parseFrom(completeWire().toByteArray());
			assertEquals(completeRecord(), toEntityExplanation(wire));
		}

		/** A score survives the round trip with its exact decimal scale. */
		@ParameterizedTest
		@ValueSource(ints = {-125, 1500})
		@DisplayName("Preserves negative and large positive decimal scales")
		void shouldPreserveExactStrength(int scale) throws Exception {
			final BigDecimal strength = BigDecimal.valueOf(123_450, scale);
			final EntityExplanation record = new EntityExplanation(List.of(new ExplainedEntity(
				7, EntityState.IN_RESULT_OFF_PAGE, Scope.LIVE, null, List.of(), null, List.of(),
				List.of(new OrderingRank(1, null, RANKED, true, true, false, 1, 1,
					new TextScore(3, 2, 1, strength), null, null)), List.of()
			)));
			assertEquals(record, toEntityExplanation(GrpcEntityExplanation.parseFrom(
				toGrpcEntityExplanation(record).toByteArray()
			)));
		}

		/** A writer or reader that maps one cut fate to another disagrees here; a kept term is never listed as cut. */
		@ParameterizedTest
		@EnumSource(value = TermFate.class, mode = EnumSource.Mode.EXCLUDE, names = "KEPT")
		@DisplayName("Preserves each cut term fate")
		void shouldPreserveCutTermFate(@Nonnull TermFate fate) throws Exception {
			final EntityExplanation record = new EntityExplanation(List.of(new ExplainedEntity(
				5, EntityState.ON_PAGE, Scope.LIVE, 1, List.of(), null, List.of(), List.of(),
				List.of(new TextSource(0, "filterBy › textMatches", "pasto", TextSourceStatus.WORDS_MISSING, null,
					List.of(new SourceWord(0, "pasto", null,
						List.of(new CutTerm(1, "pasta", FulltextTermExactness.FUZZY, 2, fate)), List.of(), List.of())),
					List.of()))
			)));

			final GrpcEntityExplanation wire =
				GrpcEntityExplanation.parseFrom(toGrpcEntityExplanation(record).toByteArray());

			final GrpcEntityExplanationCutTerm cut =
				wire.getEntities(0).getTextSources(0).getWords(0).getWouldHaveMatched(0);
			assertEquals("TERM_FATE_" + fate.name(), cut.getFate().name());
			assertEquals(record, toEntityExplanation(wire));
		}

		/** The canonical record constructor rejects rank evidence without a positive rank. */
		@Test
		@DisplayName("Validates ranking evidence received from the server")
		void shouldValidateRecordsOnRead() {
			final GrpcEntityExplanation wire = GrpcEntityExplanation.newBuilder().addEntities(
				GrpcEntityExplanationExplainedEntity.newBuilder()
					.setState(toGrpcEntityExplanationEntityState(EntityState.IN_RESULT_OFF_PAGE))
					.addOrderings(GrpcEntityExplanationOrderingRank.newBuilder()
						.setStatus(toGrpcRankingOrderingStatus(RANKED)).setRank(0))
			).build();
			assertThrows(GenericEvitaInternalError.class, () -> toEntityExplanation(wire));
		}

		/** Every declared record and component has a wire counterpart. */
		@Test
		@DisplayName("Keeps the schema aligned with the record declarations")
		void shouldMapEveryRecordComponent() {
			final Descriptor root = GrpcEntityExplanation.getDescriptor();
			assertRecordMapping(EntityExplanation.class, root);
			final List<Class<?>> nestedRecords = Arrays.stream(EntityExplanation.class.getDeclaredClasses())
				.filter(Class::isRecord).toList();
			assertEquals(nestedRecords.size(), root.getNestedTypes().size());
			for (final Class<?> nested : nestedRecords) {
				final String protoName = root.getName() + nested.getSimpleName();
				final Descriptor message = root.findNestedTypeByName(protoName);
				assertNotNull(message, protoName);
				assertRecordMapping(nested, message);
			}
			final FieldDescriptor telemetryField = GrpcQueryTelemetry.getDescriptor().findFieldByNumber(12);
			assertEquals("explainedEntities", telemetryField.getName());
			assertEquals(root, telemetryField.getMessageType());
			assertTrue(telemetryField.hasOptionalKeyword());
		}
	}

	/** Checks the three newly published enums and their wire numbers. */
	@Nested
	@DisplayName("Entity explanation enums")
	class Enums {
		/** Each entity outcome retains its wire number and meaning. */
		@ParameterizedTest
		@EnumSource(EntityState.class)
		@DisplayName("Maps each entity state")
		void shouldMapEntityState(@Nonnull EntityState value) throws Exception {
			final Scope scope = switch (value) {
				case PRIMARY_KEY_ABSENT -> null;
				case NOT_IN_SCOPE -> Scope.ARCHIVED;
				case NO_VALUES_IN_LOCALE, EXCLUDED_BY_FILTER, ON_PAGE, IN_RESULT_OFF_PAGE, FILTER_RESULT_MISMATCH ->
					Scope.LIVE;
			};
			final Integer position = value == EntityState.ON_PAGE ? 1 : null;
			final EntityExplanation record = new EntityExplanation(List.of(new ExplainedEntity(
				5, value, scope, position, List.of(), null, List.of(), List.of(), List.of()
			)));
			final GrpcEntityExplanation wire =
				GrpcEntityExplanation.parseFrom(toGrpcEntityExplanation(record).toByteArray());
			final GrpcEntityExplanationEntityState state = wire.getEntities(0).getState();
			assertEquals("GRPC_ENTITY_EXPLANATION_ENTITY_STATE_" + value.name(), state.name());
			assertEquals(value.ordinal() + 1, state.getNumber());
			assertEquals(record, toEntityExplanation(wire));
		}

		/** Each search outcome retains its wire number and meaning. */
		@ParameterizedTest
		@EnumSource(TextSourceStatus.class)
		@DisplayName("Maps each text source status")
		void shouldMapTextSourceStatus(@Nonnull TextSourceStatus value) {
			final GrpcEntityExplanationTextSourceStatus wire = toGrpcEntityExplanationTextSourceStatus(value);
			assertEquals("GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_" + value.name(), wire.name());
			assertEquals(value.ordinal() + 1, wire.getNumber());
			assertEquals(value, toTextSourceStatus(wire));
		}

		/** Each segment reason retains its wire number and meaning. */
		@ParameterizedTest
		@EnumSource(NotTakenReason.class)
		@DisplayName("Maps each reason a segment did not take the key")
		void shouldMapNotTakenReason(@Nonnull NotTakenReason value) {
			final GrpcEntityExplanationNotTakenReason wire = toGrpcEntityExplanationNotTakenReason(value);
			assertEquals("GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_" + value.name(), wire.name());
			assertEquals(value.ordinal() + 1, wire.getNumber());
			assertEquals(value, toNotTakenReason(wire));
		}

		/** An explicit unknown and any unassigned wire number are rejected for each new enum. */
		@ParameterizedTest(name = "Wire value {0}")
		@ValueSource(ints = {0, 99})
		@DisplayName("Rejects unknown enum values")
		void shouldRejectUnknownEnums(int unknown) {
			final GrpcEntityExplanationExplainedEntity entity = GrpcEntityExplanationExplainedEntity.newBuilder()
				.setStateValue(unknown).build();
			final GrpcEntityExplanationTextSource source = GrpcEntityExplanationTextSource.newBuilder()
				.setStatusValue(unknown).build();
			final GrpcEntityExplanationNotTakenBy segment = GrpcEntityExplanationNotTakenBy.newBuilder()
				.setReasonValue(unknown).build();
			final GrpcEntityExplanationExplainedEntity.Builder valid = GrpcEntityExplanationExplainedEntity.newBuilder()
				.setState(toGrpcEntityExplanationEntityState(EntityState.IN_RESULT_OFF_PAGE));
			assertAll(
				() -> assertRejects(entity),
				() -> assertRejects(valid.clone().addTextSources(source).build()),
				() -> assertRejects(valid.clone().addNotTakenBy(segment).build())
			);
		}

		/** Decodes an entity from bytes to exercise the generated enum accessor and the actual reader. */
		private void assertRejects(@Nonnull GrpcEntityExplanationExplainedEntity entity) throws Exception {
			final GrpcEntityExplanation message = GrpcEntityExplanation.parseFrom(
				GrpcEntityExplanation.newBuilder().addEntities(entity).build().toByteArray()
			);
			assertThrows(EvitaInvalidUsageException.class, () -> toEntityExplanation(message));
		}
	}

	/** Checks the public extra-result reader used by the Java client. */
	@Nested
	@DisplayName("Query telemetry transport")
	class Telemetry {
		/** A present message with no entities remains a present empty record. */
		@Test
		@DisplayName("Restores a present empty entity record")
		void shouldRestoreEmptyEntityExplanation() throws Exception {
			final EntityExplanation empty = new EntityExplanation(List.of());
			final QueryTelemetry root = new QueryTelemetry(OVERALL).recordExplainedEntities(empty);
			final GrpcQueryTelemetry wire = GrpcQueryTelemetryBuilder.buildQueryTelemetry(root.finish());
			assertTrue(wire.hasExplainedEntities());
			assertEquals(GrpcEntityExplanation.getDefaultInstance(), wire.getExplainedEntities());
			assertEquals(empty, restore(wire).getExplainedEntities());
		}

		/** The client retains the existing telemetry tree when field 12 is absent. */
		@Test
		@DisplayName("Restores older telemetry without an entity record")
		void shouldRestoreOlderTelemetry() throws Exception {
			final QueryTelemetry root = QueryTelemetry.root(OVERALL)
				.recordMetric(RECORDS_RETURNED, 1)
				.recordPlan(new FormulaPlan(1, null, 2, "constant", 3, 4L, 1, List.of()))
				.recordTextMatching(new TextMatchingExplanation(List.of()));
			root.addStep(EXECUTION_SORT_AND_SLICE)
				.recordRanking(new RankingExplanation(List.of(), List.of(), List.of()))
				.finish("sorted");
			final GrpcQueryTelemetry legacy = GrpcQueryTelemetryBuilder.buildQueryTelemetry(root.finish("query"));
			assertFalse(legacy.hasExplainedEntities());
			final QueryTelemetry restored = restore(legacy);
			assertNull(restored.getExplainedEntities());
			assertNull(restored.getSteps().getFirst().getExplainedEntities());
			assertEquals(legacy, GrpcQueryTelemetryBuilder.buildQueryTelemetry(restored));
		}

		/** Sends the wire data through the Java client's extra-result converter. */
		@Nonnull
		private QueryTelemetry restore(@Nonnull GrpcQueryTelemetry telemetry) throws Exception {
			final GrpcExtraResults results = GrpcExtraResults.newBuilder().setQueryTelemetry(telemetry).build();
			final EvitaResponseExtraResult[] restored = ResponseConverter.toExtraResults(
				entity -> fail("Entity explanation telemetry does not fetch entities"),
				new EvitaRequest(query(collection("explainedPage")), OffsetDateTime.now(), Integer.class, null),
				GrpcExtraResults.parseFrom(results.toByteArray())
			);
			assertEquals(1, restored.length);
			return assertInstanceOf(QueryTelemetry.class, restored[0]);
		}
	}
}
