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

import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.BudgetUnit;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.utils.visitor.FormulaPlanVisitor;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPreparationEvidence.SearchExpansion;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.Binding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.require.QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.textMatches;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.EXACT;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.*;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordOutcome.SEARCHED;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Folds synthetic bindings of one occurrence into outcomes, so the precedence between several bindings of one scope
 * is pinned in every binding order rather than only in the order a real query happens to produce.
 */
@DisplayName("Text matching explanation factory")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class TextMatchingExplanationFactoryTest {
	private static final FilterBy FILTER = filterBy(textMatches("amber"));

	@Test
	@DisplayName("Rejects unfilled evidence bound to a nonrepresentative fulltext formula")
	void shouldRejectUnfilledFormulaEvidence() {
		final FulltextPreparationEvidence earlier = new FulltextPreparationEvidence();
		earlier.fill(null, List.of(), List.of(), List.of(), List.of());
		final ExpandedTerm term = new ExpandedTerm(0, "amber", new BaseBitmap(1),
			ImpactView.of(new byte[]{1}), 0, EXACT, 0, 1f);
		final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term}}, null,
			new FulltextScoringPolicy(Map.of(), Map.of()), Map.of(), null);
		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula(), formula),
			List.of(earlier, new FulltextPreparationEvidence()));
		final TextMatchesIdRegistry ids = TextMatchesIdRegistry.of(new TextMatchesOccurrences(
			TextMatchesOccurrence.enumerate(FILTER), Map.of(0, List.of(binding)), false, Map.of()
		));

		assertEquals("Formula " + formula.getKey().getHash64() + " has unfilled fulltext preparation evidence.",
			assertThrows(GenericEvitaInternalError.class, () -> FormulaPlanVisitor.toPlan(formula, ids)).getMessage());
	}

	@Test
	@DisplayName("Fails when the preparation requested expansion data that never arrived")
	void shouldFailWhenRequestedExpansionIsMissing() {
		final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
		evidence.requestExpansion();
		evidence.fill(null, List.of(), List.of(), List.of(), List.of());
		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula()), List.of(evidence));

		assertEquals("Text-matching source 0 completed preparation without its requested expansion evidence.",
			assertThrows(GenericEvitaInternalError.class, () -> create(binding)).getMessage());
	}

	@Test
	@DisplayName("Fails when an expansion budget pass has no recorded unit")
	void shouldFailWhenBudgetPassHasNoUnit() {
		final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
		evidence.fill(null, List.of(), List.of(), List.of(), List.of(),
			new SearchExpansion(Map.of(), List.of(
				new FulltextPreparationEvidence.BudgetRun(new FulltextBudgetEvidence(), List.of()))));
		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula()), List.of(evidence));

		assertEquals("A fulltext budget pass has no unit.",
			assertThrows(GenericEvitaInternalError.class, () -> create(binding)).getMessage());
	}

	@Test
	@DisplayName("Fails when a budget cut names a word outside the pass's word map")
	void shouldFailWhenBudgetCutWordIsOutsideWordMap() {
		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula()),
			List.of(evidenceWithBudgetCut(5, List.of(0))));

		assertEquals("Invalid fulltext expansion coordinates for source 0: budget word 5.",
			assertThrows(GenericEvitaInternalError.class, () -> create(binding)).getMessage());
	}

	@Test
	@DisplayName("Fails when a budget cut maps to a word outside the search's split")
	void shouldFailWhenBudgetCutMapsOutsideSearchWords() {
		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula()),
			List.of(evidenceWithBudgetCut(0, List.of(3))));

		assertEquals("Invalid fulltext expansion coordinates for source 0: original word 3.",
			assertThrows(GenericEvitaInternalError.class, () -> create(binding)).getMessage());
	}

	@Test
	@DisplayName("Fails when a searched part has no captured expansion batch")
	void shouldFailWhenSearchedPartHasNoExpansionBatch() {
		final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
		evidence.fill(null, List.of(), List.of(), List.of(
			new QueryWord(0, "amber", 0, 5, false, List.of(),
				List.of(new WordInGroup(0, List.of(SEARCHED), List.of(), List.of(), List.of())))),
			List.of(0), new SearchExpansion(Map.of(), List.of()));

		final ScopeBinding binding = new ScopeBinding(LIVE, List.of(formula()), List.of(evidence));
		assertEquals("No fulltext expansion batch for source 0, word 0, group 0, part 0 with outcome SEARCHED.",
			assertThrows(GenericEvitaInternalError.class, () -> create(binding)).getMessage());
	}

	@Test
	@DisplayName("Fails when the scope evidence map omits the formula scope")
	void shouldFailWhenFormulaScopeHasNoEvidenceEntry() {
		final TextMatchesOccurrenceBinder binder = enteredBinder();
		assertEquals("Text occurrence 0 has a formula without a preparation-evidence entry for scope LIVE.",
			assertThrows(GenericEvitaInternalError.class,
				() -> binder.bindFormulas(Map.of(LIVE, formula()), Map.of())).getMessage());
	}

	@Test
	@DisplayName("Rejects mixing bindings planned with and without evidence capture")
	void shouldFailWhenScopeMixesCaptureModes() {
		final TextMatchesOccurrenceBinder binder = enteredBinder();
		binder.bindFormulas(Map.of(LIVE, formula()), Map.of(LIVE, new FulltextPreparationEvidence()));

		assertEquals("Fulltext scope LIVE mixed formula bindings with and without preparation evidence.",
			assertThrows(GenericEvitaInternalError.class,
				() -> binder.bindFormulas(Map.of(LIVE, formula()), null)).getMessage());
	}

	/**
	 * Builds filled evidence of a search without words whose single budget pass cut the first stem of a word.
	 *
	 * @param cutWord compacted word index the pass records for its first cut
	 * @param originalPositions the pass's map from compacted to original word positions
	 */
	@Nonnull
	private static FulltextPreparationEvidence evidenceWithBudgetCut(
		int cutWord, @Nonnull List<Integer> originalPositions
	) {
		final ExpandedTerm[] batch = {new ExpandedTerm(0, "amber", new BaseBitmap(1),
			ImpactView.of(new byte[]{1}), 0, EXACT, 0, 1f)};
		final FulltextBudgetEvidence pass = new FulltextBudgetEvidence();
		pass.begin(BudgetUnit.POSTINGS, 0, new ExpandedTerm[][][]{{batch}});
		pass.stem(cutWord, 0, batch, 0, 1, -1);
		final FulltextPreparationEvidence evidence = new FulltextPreparationEvidence();
		evidence.fill(null, List.of(), List.of(), List.of(), List.of(), new SearchExpansion(Map.of(),
			List.of(new FulltextPreparationEvidence.BudgetRun(pass, originalPositions))));
		return evidence;
	}

	@Nonnull
	private static TextMatchesOccurrenceBinder enteredBinder() {
		final TextMatchesOccurrenceBinder binder = new TextMatchesOccurrenceBinder(
			FILTER, TextMatchesOccurrence.enumerate(FILTER)
		);
		binder.enter(FILTER);
		binder.enter(FILTER.getChildren()[0]);
		return binder;
	}

	/** Covers how several bindings of the same owner scope decide its single outcome. */
	@Nested
	@DisplayName("Outcome of one scope")
	class OutcomeOfOneScope {
		/** A non-empty formula in any binding makes the preparation exist, whichever binding came first. */
		@Test
		@DisplayName("Reports a preparation when any binding holds a formula, in either order")
		void shouldReportPreparedWhenAnyBindingOfScopeHoldsFormula() {
			final ScopeBinding empty = new ScopeBinding(LIVE, List.of(EmptyFormula.INSTANCE), List.of());
			final ScopeBinding prepared = new ScopeBinding(LIVE, List.of(formula()), List.of());

			final TextMatchingExplanation emptyFirst = create(empty, prepared);
			final TextMatchingExplanation preparedFirst = create(prepared, empty);

			assertEquals(List.of(search(LIVE, PREPARED)), emptyFirst.searches());
			assertEquals(List.of(search(LIVE, PREPARED)), preparedFirst.searches());
		}

		/** A nested association hides the details of the whole scope, whichever binding came first. */
		@Test
		@DisplayName("Reports unavailable details when a nested binding shares the scope, in either order")
		void shouldReportDetailUnavailableWhenNestedBindingSharesScope() {
			final NestedBinding nested = new NestedBinding(LIVE, "Target", Set.of(LIVE), formula());
			final ScopeBinding prepared = new ScopeBinding(LIVE, List.of(formula()), List.of());

			final TextMatchingExplanation nestedFirst = create(nested, prepared);
			final TextMatchingExplanation preparedFirst = create(prepared, nested);

			assertEquals(List.of(search(LIVE, DETAIL_UNAVAILABLE)), nestedFirst.searches());
			assertEquals(List.of(search(LIVE, DETAIL_UNAVAILABLE)), preparedFirst.searches());
		}
	}

	/** Covers the rows of one occurrence bound in several owner scopes. */
	@Nested
	@DisplayName("Rows across scopes")
	class RowsAcrossScopes {
		/** Each scope keeps its own outcome, and rows follow the scope declaration rather than the binding order. */
		@Test
		@DisplayName("Lists scopes in declaration order with independent outcomes")
		void shouldListScopesInDeclarationOrderWhenBoundOutOfOrder() {
			final TextMatchingExplanation record = create(
				new ScopeBinding(ARCHIVED, List.of(EmptyFormula.INSTANCE), List.of()),
				new ScopeBinding(LIVE, List.of(formula()), List.of())
			);

			assertEquals(List.of(search(LIVE, PREPARED), search(ARCHIVED, MATCHES_NOTHING)), record.searches());
		}
	}

	/** Explains the single occurrence of the shared filter with the passed bindings in the passed order. */
	@Nonnull
	private static TextMatchingExplanation create(@Nonnull Binding... bindings) {
		final TextMatchesOccurrences occurrences = new TextMatchesOccurrences(
			TextMatchesOccurrence.enumerate(FILTER), Map.of(0, List.of(bindings)), false, Map.of()
		);
		return TextMatchingExplanationFactory.create(
			TextMatchesIdRegistry.of(occurrences), FILTER, Locale.ENGLISH, DEFAULT_EXPANDED_TERMS_LIMIT
		);
	}

	/** Builds the expected search of the shared occurrence in a scope. */
	@Nonnull
	private static TextSearch search(@Nonnull Scope scope, @Nonnull SearchOutcome outcome) {
		return new TextSearch(
			0, "filterBy › textMatches", "amber", Locale.ENGLISH, scope, false, outcome, null, null
		);
	}

	/** Creates a prepared formula distinct from the shared empty formula. */
	@Nonnull
	private static Formula formula() {
		return new ConstantFormula(new BaseBitmap(1));
	}
}
