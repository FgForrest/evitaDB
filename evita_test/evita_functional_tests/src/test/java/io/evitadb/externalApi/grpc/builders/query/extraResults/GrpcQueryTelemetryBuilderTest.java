/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.externalApi.grpc.builders.query.extraResults;

import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.AttributePosition;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingEntity;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingSegment;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanationSamples;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation.GrpcEntityExplanationEntityState;
import io.evitadb.externalApi.grpc.generated.GrpcFormulaPlan;
import io.evitadb.externalApi.grpc.generated.GrpcQueryTelemetry;
import io.evitadb.externalApi.grpc.testUtils.GrpcAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Tag;

import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This test verifies functionalities of methods in {@link GrpcQueryTelemetryBuilder} class.
 *
 * @author Tomáš Pozler, 2022
 */
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
class GrpcQueryTelemetryBuilderTest {
	private static final Random random = new Random();
	private static final int queryPhaseCount = QueryPhase.values().length;

	/**
	 * Arbitrary but realistic `nanoTime` base - deliberately large, so that a conversion which forgets to subtract
	 * the root start cannot accidentally produce the expected offsets.
	 */
	private static final long BASE_NANO_TIME = 987_654_321_000L;

	@Test
	void buildQueryTelemetry() {
		final QueryTelemetry queryTelemetry = createRandomQueryTelemetry();
		final GrpcQueryTelemetry grpcQueryTelemetry = GrpcQueryTelemetryBuilder.buildQueryTelemetry(queryTelemetry);
		GrpcAssertions.assertQueryTelemetry(queryTelemetry, grpcQueryTelemetry);
	}

	@Test
	void shouldNormalizeStartToOffsetFromRootThroughWholeTree() {
		final GrpcQueryTelemetry converted = GrpcQueryTelemetryBuilder.buildQueryTelemetry(createDeepQueryTelemetry());

		// the root is by definition the zero point of the query
		assertEquals(0L, converted.getStart());

		final GrpcQueryTelemetry planning = converted.getSteps(0);
		assertEquals(100L, planning.getStart());

		final GrpcQueryTelemetry planningFilter = planning.getSteps(0);
		assertEquals(150L, planningFilter.getStart());

		// fourth level - guards the recursion actually threads the root start all the way down
		assertEquals(175L, planningFilter.getSteps(0).getStart());

		assertEquals(400L, converted.getSteps(1).getStart());
	}

	@Test
	void shouldCarryStartedAtOnRootStepOnly() {
		final OffsetDateTime startedAt = OffsetDateTime.of(2026, 7, 30, 12, 34, 56, 0, ZoneOffset.ofHours(2));
		final GrpcQueryTelemetry converted = GrpcQueryTelemetryBuilder.buildQueryTelemetry(createDeepQueryTelemetry(startedAt));

		assertTrue(converted.hasStartedAt());
		assertEquals(startedAt, EvitaDataTypesConverter.toOffsetDateTime(converted.getStartedAt()));

		// only the root anchors the tree in time
		final GrpcQueryTelemetry planning = converted.getSteps(0);
		assertFalse(planning.hasStartedAt());
		assertFalse(planning.getSteps(0).hasStartedAt());
		assertFalse(converted.getSteps(1).hasStartedAt());
	}

	@Test
	void shouldTolerateMissingStartedAt() {
		assertFalse(GrpcQueryTelemetryBuilder.buildQueryTelemetry(createDeepQueryTelemetry()).hasStartedAt());
	}

	/** The server attaches the requested entity record to the root and leaves the remaining tree untouched. */
	@Test
	@DisplayName("Adds the entity record only to the telemetry root")
	void shouldCarryExplainedEntitiesOnTheRoot() {
		final QueryTelemetry telemetry = createDeepQueryTelemetry();
		final GrpcQueryTelemetry withoutExplanation = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertFalse(withoutExplanation.hasExplainedEntities());
		telemetry.recordExplainedEntities(new EntityExplanation(List.of(
			new ExplainedEntity(23, EntityState.PRIMARY_KEY_ABSENT, null, null, List.of(), null, List.of(), List.of(),
				List.of())
		)));
		final GrpcQueryTelemetry withExplanation = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertTrue(withExplanation.hasExplainedEntities());
		assertEquals(23, withExplanation.getExplainedEntities().getEntities(0).getPrimaryKey());
		assertEquals(GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_PRIMARY_KEY_ABSENT,
			withExplanation.getExplainedEntities().getEntities(0).getState());
		assertEquals(withoutExplanation, withExplanation.toBuilder().clearExplainedEntities().build());
	}

	/**
	 * Builds a deterministic four level deep telemetry tree whose starts are known constants, so that the expected
	 * offsets can be asserted exactly.
	 */
	@Nonnull
	private static QueryTelemetry createDeepQueryTelemetry() {
		return createDeepQueryTelemetry(null);
	}

	/**
	 * Builds the same tree as {@link #createDeepQueryTelemetry()}, additionally stamping the root with the passed
	 * wall-clock instant of the query start.
	 */
	@Nonnull
	private static QueryTelemetry createDeepQueryTelemetry(@Nullable OffsetDateTime startedAt) {
		final QueryTelemetry planningFilterAlternative = new QueryTelemetry(
			QueryPhase.PLANNING_FILTER_ALTERNATIVE, BASE_NANO_TIME + 175L, 10L,
			new String[0], new QueryTelemetry[0]
		);
		final QueryTelemetry planningFilter = new QueryTelemetry(
			QueryPhase.PLANNING_FILTER, BASE_NANO_TIME + 150L, 30L,
			new String[] {"Selected index: PRODUCT"}, new QueryTelemetry[] {planningFilterAlternative}
		);
		final QueryTelemetry planning = new QueryTelemetry(
			QueryPhase.PLANNING, BASE_NANO_TIME + 100L, 100L,
			new String[0], new QueryTelemetry[] {planningFilter}
		);
		final QueryTelemetry execution = new QueryTelemetry(
			QueryPhase.EXECUTION, BASE_NANO_TIME + 400L, 80L,
			new String[0], new QueryTelemetry[0]
		);
		return new QueryTelemetry(
			QueryPhase.OVERALL, BASE_NANO_TIME, 500L, startedAt,
			new String[0], new QueryTelemetry[] {planning, execution}
		);
	}

	@Nonnull
	private QueryTelemetry createRandomQueryTelemetry() {
		final QueryTelemetry queryTelemetry = new QueryTelemetry(QueryPhase.EXECUTION, UUID.randomUUID().toString(), UUID.randomUUID().toString());
		for (int i = 0; i < random.nextInt(10); i++) {
			final QueryTelemetry step = queryTelemetry.addStep(getRandomQueryPhase(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
			if (random.nextBoolean()) {
				final QueryTelemetry subStep = step.addStep(getRandomQueryPhase(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
				if (random.nextBoolean()) {
					subStep.addStep(getRandomQueryPhase(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
				}
			}
		}
		return queryTelemetry.finish();
	}

	@Test
	void shouldLeaveOutcomeFieldsUnsetForAFormulaThatNeverRan() {
		// the contract that carries the whole feature across the wire: a node the engine never executed reports
		// no cost and no result count *at all*. Defaulting either to zero would present a rejected plan
		// alternative as one that ran and matched nothing, which is the opposite of what happened
		final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.PLANNING_FILTER_ALTERNATIVE)
			.recordPlan(
				new FormulaPlan(0, null, 42L, "AND", 100L, null, null, List.of())
			)
			.finish();

		final GrpcFormulaPlan plan = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry).getPlan();

		assertTrue(plan.hasDescription());
		assertEquals(100L, plan.getEstimatedCost());
		assertFalse(plan.hasActualCost(), "A formula that never ran must not report a cost - not even zero!");
		assertFalse(plan.hasResultCount(), "A formula that never ran must not report a result count!");
		assertFalse(plan.hasRefTo(), "A described occurrence is not a back-reference!");
	}

	@Test
	void shouldCarryBackReferenceNodesWithoutDetail() {
		// the plan is a DAG: a repeat *instance* is emitted as a bare pointer, because describing it twice would
		// invite the reader to count a shared sub-tree's cost twice over
		final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.EXECUTION)
			.recordPlan(
				new FormulaPlan(
					0, null, 42L, "AND", 100L, 90L, 5, List.of(
						new FormulaPlan(1, 1, 7L, null, 10L, null, null, List.of())
					)
				)
			)
			.finish();

		final GrpcFormulaPlan reference = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry)
			.getPlan().getChildren(0);

		assertTrue(reference.hasRefTo());
		assertEquals(1, reference.getRefTo());
		assertFalse(reference.hasDescription(), "A back-reference carries no detail - the node it points at does!");
		assertEquals(0, reference.getChildrenCount(), "A back-reference carries no children!");
	}

	@Test
	void shouldRoundTripThePlanThroughTheWire() {
		// build and restore are two separate pieces of code and only a round trip exercises both; a restore that
		// dropped `id`/`refTo` would still satisfy every assertion made on the built form alone
		final FormulaPlan original = new FormulaPlan(
			0, null, 42L, "AND", 100L, 90L, 5, List.of(
				new FormulaPlan(1, null, 7L, "constant", 10L, 9L, 3, List.of()),
				new FormulaPlan(2, null, 8L, "attribute", 20L, null, null, List.of()),
				new FormulaPlan(1, 1, 7L, null, 10L, null, null, List.of())
			)
		);
		final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.EXECUTION).recordPlan(original).finish();

		final GrpcQueryTelemetry converted = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		GrpcAssertions.assertQueryTelemetry(telemetry, converted);
	}

	@Nonnull
	private QueryPhase getRandomQueryPhase() {
		return QueryPhase.values()[random.nextInt(queryPhaseCount)];
	}

	/** Keeps an empty record present on the root while leaving each child without a record. */
	@Test
	@DisplayName("Carries a present empty text-matching record on the root only")
	@Tag(FULLTEXT)
	void shouldKeepTextMatchingOnTheRootWhenNoTextWasSearched() {
		final QueryTelemetry telemetry = createDeepQueryTelemetry()
			.recordTextMatching(new TextMatchingExplanation(List.of()));
		final GrpcQueryTelemetry grpc = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertTrue(grpc.hasTextMatching());
		assertEquals(0, grpc.getTextMatching().getSearchesCount());
		GrpcAssertions.assertQueryTelemetry(telemetry, grpc);
	}

	/** Keeps the field absent when the telemetry root did not receive a record. */
	@Test
	@DisplayName("Omits the text-matching field when no record was measured")
	@Tag(FULLTEXT)
	void shouldOmitTextMatchingWhenNoRecordWasMeasured() {
		final QueryTelemetry telemetry = createDeepQueryTelemetry();
		final GrpcQueryTelemetry grpc = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertFalse(grpc.hasTextMatching());
		GrpcAssertions.assertQueryTelemetry(telemetry, grpc);
	}

	/** Verifies the builder sends the complete record through the new field. */
	@Test
	@DisplayName("Carries the complete text-matching record on the root")
	@Tag(FULLTEXT)
	void shouldCarryAllTextMatchingDetails() {
		final QueryTelemetry telemetry = createDeepQueryTelemetry()
			.recordTextMatching(TextMatchingExplanationSamples.complete());
		final GrpcQueryTelemetry grpc = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertTrue(grpc.hasTextMatching());
		GrpcAssertions.assertQueryTelemetry(telemetry, grpc);
	}

	/** Sends a populated ranking record on the nested step that recorded it, and on no other node. */
	@Test
	@DisplayName("Carries the ranking record on the recording step only")
	@Tag(FULLTEXT)
	void shouldCarryRankingOnTheRecordingStepOnly() {
		final QueryTelemetry telemetry = createDeepQueryTelemetry();
		telemetry.getSteps().getFirst().getSteps().getFirst().recordRanking(new RankingExplanation(
			List.of(new RankingSegment(
				0, null, "orderBy(attributeNatural('code',ASC))", null, true, 1, 1, true, List.of()
			)),
			List.of(),
			List.of(new RankingEntity(7, 1, 0, null, new AttributePosition("code", 1, 9_007_199_254_740_993L), null))
		));
		final GrpcQueryTelemetry grpc = GrpcQueryTelemetryBuilder.buildQueryTelemetry(telemetry);
		assertFalse(grpc.hasRanking());
		assertTrue(grpc.getSteps(0).getSteps(0).hasRanking());
		GrpcAssertions.assertQueryTelemetry(telemetry, grpc);
	}
}
