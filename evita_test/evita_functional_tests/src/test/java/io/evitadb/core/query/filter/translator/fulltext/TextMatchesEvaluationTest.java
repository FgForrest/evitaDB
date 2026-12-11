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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.api.query.Query;
import io.evitadb.core.Evita;
import io.evitadb.core.metric.event.query.TextMatchClassifiedEvent;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.utils.ReflectionUtils;
import jdk.jfr.Recording;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchMetricFunctionalTest.*;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises evaluation against the formulas prepared by the root query planner. */
@DisplayName("Evaluating text-source membership")
@Tag(ENGINE)
@Tag(FULLTEXT)
@Isolated
class TextMatchesEvaluationTest implements EvitaTestSupport {

	/** Counts from two scopes intersect the final result and overlap at one primary key. */
	@Test
	@DisplayName("Counts per source and unions overlapping matches from both scopes")
	void shouldCountOverlappingSourcesAcrossScopes() {
		withActiveDemand("evaluation-scopes", evita -> {
			final Query query = search(scope(LIVE, ARCHIVED), or(textMatches("amber "), textMatches("copper ")),
				entityPrimaryKeyInSet(1, 2, 4));
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(evita, session, query);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				for (int id = 0; id < 2; id++) {
					assertEquals(List.of(LIVE, ARCHIVED), plan.getTextMatchesOccurrences().bindings(id)
						.stream().map(ScopeBinding.class::cast).map(ScopeBinding::scope).sorted().toList());
				}
				try (final QueryExecutionContext execution = context.createExecutionContext(false, null)) {
					plan.getFilter().initialize(execution);
					final Bitmap result = plan.getFilter().compute();
					assertArrayEquals(new int[]{1, 2, 4}, result.getArray());
					final TextMatchesEvaluation evaluation = execution.getTextMatchesEvaluation(plan);
					assertSame(evaluation, execution.getTextMatchesEvaluation(plan));
					assertEquals("matched", evaluation.textMatch());
					final TextMatchesOccurrences snapshot = plan.getTextMatchesOccurrences();
					assertArrayEquals(new int[]{1, 2}, matchingKeys(singleSource(snapshot, 0), result, execution));
					assertArrayEquals(new int[]{1, 4}, matchingKeys(singleSource(snapshot, 1), result, execution));
					assertArrayEquals(new int[]{1, 2, 4}, matchingKeys(snapshot, result, execution));
				}
			});
		});
	}

	/** Exercises a real empty binding and an unbound source with a nonempty result. */
	@Test
	@DisplayName("Distinguishes an evaluated empty formula from missing preparation")
	void shouldDistinguishEmptyBindingFromMissingBinding() {
		withActiveDemand("evaluation-empty-binding", evita -> {
			final Query query = search(or(textMatches("..."), entityPrimaryKeyInSet(1)));
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(evita, session, query);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final TextMatchesOccurrences snapshot = plan.getTextMatchesOccurrences();
				final ScopeBinding binding = assertInstanceOf(ScopeBinding.class, snapshot.bindings(0).getFirst());
				assertEquals(List.of(EmptyFormula.INSTANCE), binding.formulas());
				try (final QueryExecutionContext execution = context.createExecutionContext(false, null)) {
					plan.getFilter().initialize(execution);
					assertEquals(1, plan.getFilter().compute().size());
					final TextMatchesEvaluation evaluation = execution.getTextMatchesEvaluation(plan);
					assertEquals("noMatch", evaluation.textMatch());
					final TextMatchesEvaluation unbound = TextMatchesEvaluation.evaluate(
						new TextMatchesOccurrences(snapshot.occurrences(), Map.of(), false, Map.of()),
						plan.getFilter().compute(), execution
					);
					assertEquals("unknown", unbound.textMatch());
				}
			});
		});
	}

	/** The empty filter result needs no text computation, even for an optimizer-pruned source. */
	@Test
	@DisplayName("An empty result assigns zero without computing the pruned text formula")
	void shouldShortCircuitWithEmptyResult() {
		withActiveDemand("evaluation-empty-result", evita -> {
			final Query query = search(or(
				and(textMatches("amber "), referenceHaving(LINKS, entityPrimaryKeyInSet(999))),
				entityPrimaryKeyInSet(999)
			));
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(evita, session, query);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final ScopeBinding binding = assertInstanceOf(ScopeBinding.class,
					plan.getTextMatchesOccurrences().bindings(0).getFirst());
				final Formula formula = binding.formulas().getFirst();
				try (final QueryExecutionContext execution = context.createExecutionContext(false, null)) {
					assertNull(formula.getMemoizedResult());
					plan.getFilter().initialize(execution);
					assertTrue(plan.getFilter().compute().isEmpty());
					final TextMatchesEvaluation evaluation = execution.getTextMatchesEvaluation(plan);
					assertEquals("noMatch", evaluation.textMatch());
					assertNull(formula.getMemoizedResult());
					final Formula unreadable = new ConstantFormula(new BaseBitmap(1)) {
						/** Fails if evaluation inspects a binding for the empty result. */
						@Nullable
						@Override
						public Bitmap getMemoizedResult() {
							throw new AssertionError("An empty result must skip the bindings.");
						}
					};
					final TextMatchesOccurrences snapshot = new TextMatchesOccurrences(
						plan.getTextMatchesOccurrences().occurrences(),
						Map.of(0, List.of(new ScopeBinding(LIVE, List.of(unreadable), List.of()))), false, Map.of()
					);
					assertEquals("noMatch",
						TextMatchesEvaluation.evaluate(snapshot, plan.getFilter().compute(), execution).textMatch());
				}
			});
		});
	}

	/** Checks that evaluation uses a detached leaf when the optimizer removed the original. */
	@Test
	@DisplayName("A pruned source contributes membership without acquiring execution state")
	void shouldEvaluatePrunedSourceWithoutModifyingItsPreparation() {
		withActiveDemand("evaluation-pruned-source", evita -> {
			final Query query = search(or(
				and(textMatches("amber "), textMatches("...")),
				entityPrimaryKeyInSet(1)
			));
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(evita, session, query);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final ScopeBinding binding = assertInstanceOf(ScopeBinding.class,
					plan.getTextMatchesOccurrences().bindings(0).getFirst());
				final Formula formula = binding.formulas().getFirst();
				final QueryExecutionContext preparationContext = ReflectionUtils.getFieldValue(
					formula, "executionContext"
				);
				assertNotNull(preparationContext);
				try (final QueryExecutionContext execution = context.createExecutionContext(false, null)) {
					plan.getFilter().initialize(execution);
					assertArrayEquals(new int[]{1}, plan.getFilter().compute().getArray());
					assertSame(preparationContext, ReflectionUtils.getFieldValue(formula, "executionContext"));
					assertNull(formula.getMemoizedResult());
					final TextMatchesEvaluation evaluation = execution.getTextMatchesEvaluation(plan);
					assertEquals("matched", evaluation.textMatch());
					final TextMatchesOccurrences snapshot = plan.getTextMatchesOccurrences();
					assertArrayEquals(
						new int[]{1}, matchingKeys(singleSource(snapshot, 0), plan.getFilter().compute(), execution)
					);
					assertArrayEquals(
						new int[0], matchingKeys(singleSource(snapshot, 1), plan.getFilter().compute(), execution)
					);
					assertEquals("noMatch", TextMatchesEvaluation.evaluate(
						singleSource(snapshot, 1), plan.getFilter().compute(), execution
					).textMatch());
					assertSame(preparationContext, ReflectionUtils.getFieldValue(formula, "executionContext"));
					assertNull(formula.getMemoizedResult());
				}
			});
		});
	}

	/** Only reference sources carry nested bindings, so one on an own-text source is an internal error. */
	@Test
	@DisplayName("Rejects a reference binding on an own-text source")
	void shouldRejectNestedBindingOnOwnTextSource() {
		withActiveDemand("evaluation-nested-binding", evita -> {
			final Query query = search(textMatches("amber "));
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(evita, session, query);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final TextMatchesOccurrences snapshot = new TextMatchesOccurrences(
					plan.getTextMatchesOccurrences().occurrences(),
					Map.of(0, List.of(new NestedBinding(LIVE, ITEM, Set.of(LIVE), EmptyFormula.INSTANCE))),
					false, Map.of()
				);
				try (final QueryExecutionContext execution = context.createExecutionContext(false, null)) {
					final GenericEvitaInternalError error = assertThrows(GenericEvitaInternalError.class,
						() -> TextMatchesEvaluation.evaluate(snapshot, new BaseBitmap(1), execution));
					assertTrue(error.getMessage().contains("reference binding"), error.getMessage());
				}
			});
		});
	}

	/**
	 * Runs a test on the shared fixture while a recording subscribes to the classification event. Without the
	 * subscription the root planner resolves no occurrence demand and publishes no bindings to evaluate.
	 * @param name directory label of the test catalog
	 * @param test the test body
	 */
	private void withActiveDemand(@Nonnull String name, @Nonnull Consumer<Evita> test) {
		final TestPaths paths = createTestPaths(name);
		try (
			final Evita evita = createEvita(newTestEvitaConfigurationBuilder(paths), true);
			final Recording recording = new Recording()
		) {
			recording.enable(TextMatchClassifiedEvent.class);
			recording.start();
			test.accept(evita);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Isolates one positive source without changing its planned scope bindings. */
	@Nonnull
	private static TextMatchesOccurrences singleSource(@Nonnull TextMatchesOccurrences snapshot, int id) {
		return new TextMatchesOccurrences(
			List.of(snapshot.occurrences().get(id)), Map.of(id, snapshot.bindings(id)), false, Map.of()
		);
	}

	/** Uses the production classifier with each individual result key to recover the fixture's membership. */
	@Nonnull
	private static int[] matchingKeys(
		@Nonnull TextMatchesOccurrences snapshot, @Nonnull Bitmap result, @Nonnull QueryExecutionContext execution
	) {
		return Arrays.stream(result.getArray())
			.filter(key -> "matched".equals(TextMatchesEvaluation.evaluate(snapshot, new BaseBitmap(key), execution)
				.textMatch()))
			.toArray();
	}
}
