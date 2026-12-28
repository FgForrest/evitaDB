/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.api.Tag;

import javax.annotation.Nonnull;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;

/**
 * This test verifies {@link QueryTelemetry} contract.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("QueryTelemetry")
@Tag(CONTRACT)
@Tag(QUERY)
class QueryTelemetryTest implements EvitaTestSupport {

	@Nested
	@DisplayName("Constructor with operation and arguments")
	class LiveConstructor {

		@Test
		@DisplayName("should create telemetry with operation")
		void shouldCreateTelemetryWithOperation() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			assertEquals(QueryPhase.OVERALL, telemetry.getOperation());
			assertTrue(telemetry.getStart() > 0);
			assertEquals(0, telemetry.getSpentTime());
			assertTrue(telemetry.getSteps().isEmpty());
		}

		@Test
		@DisplayName("should create telemetry with arguments")
		void shouldCreateTelemetryWithArguments() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.PLANNING, "arg1", "arg2");
			assertEquals(QueryPhase.PLANNING, telemetry.getOperation());
			assertArrayEquals(new String[]{"arg1", "arg2"}, telemetry.getArguments());
		}

		@Test
		@DisplayName("should create telemetry with no arguments")
		void shouldCreateTelemetryWithNoArguments() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.EXECUTION);
			assertEquals(0, telemetry.getArguments().length);
		}
	}

	@Nested
	@DisplayName("Deserialization constructor")
	class DeserializationConstructor {

		@Test
		@DisplayName("should create telemetry from deserialized data")
		void shouldCreateTelemetryFromDeserializedData() {
			final QueryTelemetry step = new QueryTelemetry(
				QueryPhase.PLANNING_FILTER,
				100L, 500L,
				new String[]{"filter1"},
				new QueryTelemetry[0]
			);
			assertEquals(QueryPhase.PLANNING_FILTER, step.getOperation());
			assertEquals(100L, step.getStart());
			assertEquals(500L, step.getSpentTime());
			assertArrayEquals(new String[]{"filter1"}, step.getArguments());
			assertTrue(step.getSteps().isEmpty());
		}

		@Test
		@DisplayName("should populate steps from deserialized data")
		void shouldPopulateStepsFromDeserializedData() {
			final QueryTelemetry innerStep = new QueryTelemetry(
				QueryPhase.PLANNING_FILTER,
				100L, 200L,
				new String[]{},
				new QueryTelemetry[0]
			);
			final QueryTelemetry telemetry = new QueryTelemetry(
				QueryPhase.PLANNING,
				50L, 1000L,
				new String[]{},
				new QueryTelemetry[]{innerStep}
			);
			assertEquals(1, telemetry.getSteps().size());
			assertEquals(QueryPhase.PLANNING_FILTER, telemetry.getSteps().getFirst().getOperation());
		}
	}

	@Nested
	@DisplayName("finish methods")
	class FinishMethods {

		@Test
		@DisplayName("should set spent time on finish")
		void shouldSetSpentTimeOnFinish() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			// small delay to ensure non-zero spent time
			final QueryTelemetry result = telemetry.finish();
			assertSame(telemetry, result);
			assertTrue(telemetry.getSpentTime() >= 0);
		}

		@Test
		@DisplayName("should set arguments on finish with arguments")
		void shouldSetArgumentsOnFinishWithArguments() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			telemetry.finish("result1", "result2");
			assertArrayEquals(new String[]{"result1", "result2"}, telemetry.getArguments());
		}

		@Test
		@DisplayName("finish with arguments should reject when arguments already set")
		void finishWithArgumentsShouldRejectWhenArgumentsAlreadySet() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL, "existing");
			assertThrows(Exception.class, () -> telemetry.finish("new"));
		}

		@Test
		@DisplayName("should produce consistent timing when finish called twice")
		void shouldProduceConsistentTimingWhenFinishCalledTwice() {
			final long start = System.nanoTime();
			final QueryTelemetry telemetry = new QueryTelemetry(
				QueryPhase.OVERALL,
				start, 0L,
				new String[]{},
				new QueryTelemetry[0]
			);
			telemetry.finish();
			final long firstFinish = telemetry.getSpentTime();
			telemetry.finish();
			final long secondFinish = telemetry.getSpentTime();
			// With = assignment, finish() recalculates from start each time
			// both values should be similar (second slightly larger due to elapsed time)
			assertTrue(firstFinish >= 0);
			assertTrue(secondFinish >= firstFinish);
		}
	}

	@Nested
	@DisplayName("addStep methods")
	class AddStepMethods {

		@Test
		@DisplayName("should add step with operation and arguments")
		void shouldAddStepWithOperationAndArguments() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			final QueryTelemetry step = telemetry.addStep(QueryPhase.PLANNING, "arg1");
			assertNotNull(step);
			assertEquals(QueryPhase.PLANNING, step.getOperation());
			assertEquals(1, telemetry.getSteps().size());
		}

		@Test
		@DisplayName("should add existing telemetry as step")
		void shouldAddExistingTelemetryAsStep() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			final QueryTelemetry existingStep = new QueryTelemetry(QueryPhase.EXECUTION);
			telemetry.addStep(existingStep);
			assertEquals(1, telemetry.getSteps().size());
			assertSame(existingStep, telemetry.getSteps().getFirst());
		}

		@Test
		@DisplayName("should support multiple nested steps")
		void shouldSupportMultipleNestedSteps() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			telemetry.addStep(QueryPhase.PLANNING);
			telemetry.addStep(QueryPhase.EXECUTION);
			telemetry.addStep(QueryPhase.FETCHING);
			assertEquals(3, telemetry.getSteps().size());
		}
	}

	@Nested
	@DisplayName("toString")
	class ToString {

		@Test
		@DisplayName("should produce non-empty string")
		void shouldProduceNonEmptyString() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			telemetry.finish();
			final String result = telemetry.toString();
			assertNotNull(result);
			assertFalse(result.isEmpty());
		}

		@Test
		@DisplayName("should contain operation name")
		void shouldContainOperationName() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			telemetry.finish();
			assertTrue(telemetry.toString().contains("OVERALL"));
		}

		@Test
		@DisplayName("should contain arguments")
		void shouldContainArguments() {
			final QueryTelemetry telemetry = new QueryTelemetry(
				QueryPhase.PLANNING,
				100L, 500L,
				new String[]{"myArgument"},
				new QueryTelemetry[0]
			);
			final String result = telemetry.toString();
			assertTrue(result.contains("myArgument"));
		}

		@Test
		@DisplayName("should indent nested steps")
		void shouldIndentNestedSteps() {
			final QueryTelemetry telemetry = new QueryTelemetry(
				QueryPhase.OVERALL,
				100L, 1000L,
				new String[]{},
				new QueryTelemetry[]{
					new QueryTelemetry(
						QueryPhase.PLANNING,
						100L, 500L,
						new String[]{},
						new QueryTelemetry[0]
					)
				}
			);
			final String result = telemetry.toString();
			// nested step should be indented
			assertTrue(result.contains("     PLANNING"));
		}
	}

	/** Exercises storage, value semantics and rendering of the text matching record. */
	@Nested
	@DisplayName("Text matching record")
	@Tag(FULLTEXT)
	class TextMatchingRecord {
		/** Recording returns the node and preserves the exact record. */
		@Test
		@DisplayName("Stores the record and returns the node")
		void shouldReturnNodeWhenRecordingTextMatching() {
			final QueryTelemetry node = new QueryTelemetry(QueryPhase.OVERALL);
			final TextMatchingExplanation record = new TextMatchingExplanation(List.of());
			assertNull(node.getTextMatching());
			assertSame(node, node.recordTextMatching(record));
			assertSame(record, node.getTextMatching());
		}

		/** Record presence participates in telemetry equality. */
		@Test
		@DisplayName("Distinguishes nodes that differ only by their record")
		void shouldCompareUnequalWhenOnlyRecordDiffers() {
			final QueryTelemetry first = new QueryTelemetry(QueryPhase.OVERALL, 100L, 500L,
				new String[0], new QueryTelemetry[0]);
			final QueryTelemetry second = new QueryTelemetry(QueryPhase.OVERALL, 100L, 500L,
				new String[0], new QueryTelemetry[0]);
			assertEquals(first, second);
			second.recordTextMatching(new TextMatchingExplanation(List.of()));
			assertNotEquals(first, second);
			first.recordTextMatching(new TextMatchingExplanation(List.of()));
			assertEquals(first, second);
		}

		/** Metrics and plan data alone leave the original timings text intact. */
		@Test
		@DisplayName("Retains the exact timings text when the record is absent")
		void shouldKeepOriginalTextWhenTextMatchingIsAbsent() {
			final QueryTelemetry root = new QueryTelemetry(QueryPhase.OVERALL);
			final QueryTelemetry step = root.addStep(QueryPhase.PLANNING, "alternate");
			root.recordMetric(StepMetric.RECORDS_RETURNED, 1);
			root.recordPlan(new FormulaPlan(0, null, 0L, "winner", 1, 1L, 1, List.of()));
			step.recordPlan(new FormulaPlan(0, null, 0L, "alternate", 2, null, null, List.of()));
			assertEquals("OVERALL: 0\n     PLANNING(alternate) : 0\n", root.toString());
			root.recordTextMatching(new TextMatchingExplanation(List.of()));
			assertTrue(root.toString().contains("\n   · textMatching:\n     no text searched\n     PLANNING"));
			assertFalse(root.toString().contains("#0 alternate"));
		}

		/** Expanded telemetry prints metrics in enum order and plan references at their tree depth. */
		@Test
		@DisplayName("Prints the metrics, plan hierarchy and record when present")
		void shouldAppendDetailsWhenTextMatchingIsPresent() {
			final QueryTelemetry root = new QueryTelemetry(QueryPhase.OVERALL);
			root.recordMetric(StepMetric.PREFETCHED, false).recordMetric(StepMetric.ACTUAL_CARDINALITY, 4)
				.recordMetric(StepMetric.ESTIMATED_CARDINALITY, 6);
			root.recordPlan(new FormulaPlan(0, null, 0L, "parent", 6, 3L, 4, List.of(
				new FormulaPlan(1, null, 1L, "child", 2, null, null, List.of()),
				new FormulaPlan(1, 1, 1L, null, 0, null, null, List.of())
			)));
			root.recordTextMatching(new TextMatchingExplanation(List.of()));
			final String result = root.toString();
			assertTrue(result.contains(
				"\n   · metrics: ESTIMATED_CARDINALITY=6, ACTUAL_CARDINALITY=4, PREFETCHED=false"
			));
			assertTrue(result.contains("""

				   · plan:
				     #0 parent · estimated 6 · actual 3 · result 4
				       #1 child · estimated 2
				       → #1
				   · textMatching:
				     no text searched
				"""));
			root.recordMetric(StepMetric.PREFETCHED, true);
			assertTrue(root.toString().contains(
				"\n   · metrics: ESTIMATED_CARDINALITY=6, ACTUAL_CARDINALITY=4, PREFETCHED=true\n"));
		}

		/** A record without metrics or plan adds only its own section to the timings text. */
		@Test
		@DisplayName("Prints only the record section when no metrics or plan are recorded")
		void shouldPrintRecordOnlyWhenNoMetricsAndNoPlanAreRecorded() {
			final QueryTelemetry root = new QueryTelemetry(QueryPhase.OVERALL);
			root.recordTextMatching(new TextMatchingExplanation(List.of()));
			assertEquals("OVERALL: 0\n   · textMatching:\n     no text searched\n", root.toString());
		}
	}

	/** Pins the ranking block's position in the telemetry tree. */
	@Nested
	@DisplayName("Ranking record text")
	@Tag(FULLTEXT)
	class RankingTextBlock {
		/** A sort node prints its ranking after text matching and before its children. */
		@Test
		@DisplayName("Prints ranking only under the sort step that carries it")
		void shouldPrintRankingAtSortNodeWhenRecorded() {
			assertEquals("""
				OVERALL: 0
				     PLANNING: 0
				     EXECUTION: 0
				          EXECUTION_SORT_AND_SLICE: 0
				             · textMatching:
				               no text searched
				             · ranking:
				               ranking · 1 entity on the page
				               entities
				                 1. #7
				               FETCHING: 0
				          FETCHING: 0
				""", rankedTelemetryTextTree(true).toString());
		}

		/** The same telemetry retains the full baseline text when its sort node has no ranking. */
		@Test
		@DisplayName("Preserves the baseline with no ranking on the sort step")
		void shouldKeepRankingTreeTextWhenSortHasNoRecord() {
			assertEquals("""
				OVERALL: 0
				     PLANNING: 0
				     EXECUTION: 0
				          EXECUTION_SORT_AND_SLICE: 0
				             · textMatching:
				               no text searched
				               FETCHING: 0
				          FETCHING: 0
				""", rankedTelemetryTextTree(false).toString());
		}

		/**
		 * The engine records text matching and explained entities on the root and ranking on the sort step, so every
		 * line of a multi-line ranking block takes the sort step's indentation while the root blocks precede the
		 * children.
		 */
		@Test
		@DisplayName("Indents every ranking line under a nested sort step below the root records")
		void shouldIndentEveryRankingLineWhenSortStepIsNested() {
			final QueryTelemetry root = new QueryTelemetry(QueryPhase.OVERALL);
			root.recordTextMatching(new TextMatchingExplanation(List.of()));
			root.recordExplainedEntities(new EntityExplanation(List.of(
				new ExplainedEntity(
					7, EntityState.ON_PAGE, Scope.LIVE, 1, List.of(), null, List.of(), List.of(), List.of()
				)
			)));
			root.addStep(QueryPhase.PLANNING);
			final QueryTelemetry execution = root.addStep(QueryPhase.EXECUTION);
			final QueryTelemetry sort = execution.addStep(QueryPhase.EXECUTION_SORT_AND_SLICE);
			sort.recordRanking(new RankingExplanation(List.of(), List.of(), List.of(
				new RankingExplanation.RankingEntity(7, 1, null, null, null, null),
				new RankingExplanation.RankingEntity(8, 2, null, null, null, null)
			)));
			sort.addStep(QueryPhase.FETCHING);
			execution.addStep(QueryPhase.FETCHING);
			assertEquals("""
				OVERALL: 0
				   · textMatching:
				     no text searched
				   · explainedEntities:
				     #7 ON_PAGE · scope LIVE · position 1
				     PLANNING: 0
				     EXECUTION: 0
				          EXECUTION_SORT_AND_SLICE: 0
				             · ranking:
				               ranking · 2 entities on the page
				               entities
				                 1. #7
				                 2. #8
				               FETCHING: 0
				          FETCHING: 0
				""", root.toString());
		}

		/** Builds the same fixed-timing tree with or without a ranking block. */
		@Nonnull
		private QueryTelemetry rankedTelemetryTextTree(boolean recordRanking) {
			final QueryTelemetry root = new QueryTelemetry(QueryPhase.OVERALL);
			root.addStep(QueryPhase.PLANNING);
			final QueryTelemetry execution = root.addStep(QueryPhase.EXECUTION);
			final QueryTelemetry sort = execution.addStep(QueryPhase.EXECUTION_SORT_AND_SLICE);
			sort.recordTextMatching(new TextMatchingExplanation(List.of()));
			sort.addStep(QueryPhase.FETCHING);
			execution.addStep(QueryPhase.FETCHING);
			if (recordRanking) {
				sort.recordRanking(new RankingExplanation(List.of(), List.of(),
					List.of(new RankingExplanation.RankingEntity(7, 1, null, null, null, null))));
			}
			return root;
		}
	}

	@Nested
	@DisplayName("equals and hashCode")
	class EqualsAndHashCode {

		@Test
		@DisplayName("should be equal when same data")
		void shouldBeEqualWhenSameData() {
			final QueryTelemetry one = new QueryTelemetry(
				QueryPhase.OVERALL,
				100L, 500L,
				new String[]{"arg1"},
				new QueryTelemetry[0]
			);
			final QueryTelemetry two = new QueryTelemetry(
				QueryPhase.OVERALL,
				100L, 500L,
				new String[]{"arg1"},
				new QueryTelemetry[0]
			);
			assertEquals(one, two);
			assertEquals(one.hashCode(), two.hashCode());
		}

		@Test
		@DisplayName("should not be equal when different operation")
		void shouldNotBeEqualWhenDifferentOperation() {
			final QueryTelemetry one = new QueryTelemetry(
				QueryPhase.OVERALL,
				100L, 500L,
				new String[]{},
				new QueryTelemetry[0]
			);
			final QueryTelemetry two = new QueryTelemetry(
				QueryPhase.PLANNING,
				100L, 500L,
				new String[]{},
				new QueryTelemetry[0]
			);
			assertNotEquals(one, two);
		}
	}

	@Nested
	@DisplayName("QueryPhase enum")
	class QueryPhaseEnum {

		@Test
		@DisplayName("should have all expected phases")
		void shouldHaveAllExpectedPhases() {
			final QueryPhase[] phases = QueryPhase.values();
			assertTrue(phases.length > 0);
			// verify some key phases exist
			assertNotNull(QueryPhase.OVERALL);
			assertNotNull(QueryPhase.PLANNING);
			assertNotNull(QueryPhase.EXECUTION);
			assertNotNull(QueryPhase.FETCHING);
		}

		@Test
		@DisplayName("should resolve from name")
		void shouldResolveFromName() {
			assertEquals(QueryPhase.OVERALL, QueryPhase.valueOf("OVERALL"));
			assertEquals(QueryPhase.PLANNING, QueryPhase.valueOf("PLANNING"));
		}
	}

	@Nested
	@DisplayName("step metrics")
	class StepMetrics {

		@Test
		@DisplayName("should report no metrics on a step nothing was recorded on")
		void shouldReportNoMetricsOnUntouchedStep() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL);
			// this is the zero-cost guarantee in its smallest observable form: a step nobody measured allocates no
			// metric storage at all, which is what a query that did not ask for telemetry produces at every node
			assertFalse(telemetry.hasMetrics());
			for (final StepMetric metric : StepMetric.values()) {
				assertTrue(telemetry.getMetric(metric).isEmpty(), metric + " should not be reported");
			}
		}

		@Test
		@DisplayName("should read back a recorded metric")
		void shouldReadBackRecordedMetric() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.ACTUAL_CARDINALITY, 4200L);
			assertTrue(telemetry.hasMetrics());
			assertEquals(4200L, telemetry.getMetric(StepMetric.ACTUAL_CARDINALITY).orElseThrow());
		}

		@Test
		@DisplayName("should keep other metrics unset when one is recorded")
		void shouldKeepOtherMetricsUnsetWhenOneIsRecorded() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.ACTUAL_CARDINALITY, 1L);
			// recording allocates storage for every metric at once, so this is what proves the slots the caller did
			// not write stay unset rather than defaulting to the array's zero fill
			for (final StepMetric metric : StepMetric.values()) {
				if (metric != StepMetric.ACTUAL_CARDINALITY) {
					assertTrue(telemetry.getMetric(metric).isEmpty(), metric + " should not be reported");
				}
			}
		}

		@Test
		@DisplayName("should distinguish a metric measured as zero from one never measured")
		void shouldDistinguishMeasuredZeroFromUnmeasured() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.IO_FETCH_COUNT, 0L);
			// a query answered entirely from indexes really does perform zero storage reads, and that is a different
			// statement from the engine not having counted them - collapsing the two would make "no I/O" and "no
			// data" indistinguishable to a client
			assertTrue(telemetry.getMetric(StepMetric.IO_FETCH_COUNT).isPresent());
			assertEquals(0L, telemetry.getMetric(StepMetric.IO_FETCH_COUNT).orElseThrow());
			assertTrue(telemetry.getMetric(StepMetric.RECORDS_RETURNED).isEmpty());
		}

		@Test
		@DisplayName("should overwrite a metric recorded twice")
		void shouldOverwriteMetricRecordedTwice() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.ESTIMATED_COST, 10L)
				.recordMetric(StepMetric.ESTIMATED_COST, 20L);
			// unlike finish(String...), recording carries no one-shot rule - the last measurement wins
			assertEquals(20L, telemetry.getMetric(StepMetric.ESTIMATED_COST).orElseThrow());
		}

		@Test
		@DisplayName("should pack a flag metric into the numeric container")
		void shouldPackFlagMetric() {
			final QueryTelemetry prefetched = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.PREFETCHED, true);
			final QueryTelemetry notPrefetched = new QueryTelemetry(QueryPhase.OVERALL)
				.recordMetric(StepMetric.PREFETCHED, false);
			assertEquals(1L, prefetched.getMetric(StepMetric.PREFETCHED).orElseThrow());
			// false must be a recorded 0 rather than an absent metric - "the planner did not prefetch" is a fact
			// worth publishing, and the external APIs turn it back into a boolean
			assertEquals(0L, notPrefetched.getMetric(StepMetric.PREFETCHED).orElseThrow());
		}

		@Test
		@DisplayName("should record metrics independently of the step lifecycle")
		void shouldRecordMetricsIndependentlyOfLifecycle() {
			final QueryTelemetry telemetry = new QueryTelemetry(QueryPhase.OVERALL, "description");
			telemetry.finish();
			telemetry.recordMetric(StepMetric.RECORDS_RETURNED, 20L);
			// metrics are attached to the query-level root *after* the response has been assembled, so recording
			// onto an already finished step has to work - it is the normal path, not an edge case
			assertEquals(20L, telemetry.getMetric(StepMetric.RECORDS_RETURNED).orElseThrow());
			assertArrayEquals(new String[]{"description"}, telemetry.getArguments());
			assertTrue(telemetry.getSpentTime() > 0);
		}

		@Test
		@DisplayName("should distinguish steps that differ only in metrics")
		void shouldDistinguishStepsDifferingOnlyInMetrics() {
			final QueryTelemetry one = new QueryTelemetry(
				QueryPhase.OVERALL, 100L, 500L, new String[]{}, new QueryTelemetry[0]
			).recordMetric(StepMetric.ACTUAL_CARDINALITY, 1L);
			final QueryTelemetry two = new QueryTelemetry(
				QueryPhase.OVERALL, 100L, 500L, new String[]{}, new QueryTelemetry[0]
			).recordMetric(StepMetric.ACTUAL_CARDINALITY, 2L);
			// metrics are part of what a step *is*, not a derived view of it, so equality has to see them - this is
			// what makes a round trip through the gRPC driver checkable by comparing trees
			assertNotEquals(one, two);
		}
	}
}
