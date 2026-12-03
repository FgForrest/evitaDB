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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

/** Hand-built records for transport tests independent of the query planner. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TextMatchingExplanationSamples {
	/**
	 * Fills every record type and uses distinct numbers within each record to expose field swaps. Several nullable
	 * components are set on some rows and left null on others.
	 *
	 * @return prepared and empty searches with detailed expansion and budget data
	 */
	@Nonnull
	public static TextMatchingExplanation complete() {
		return textMatchingPresenceSample(false);
	}

	/**
	 * Exercises presence when nullable scalars carry their wire defaults.
	 *
	 * @return the complete sample with its present nullable scalars set to their defaults
	 */
	@Nonnull
	public static TextMatchingExplanation zeroes() {
		return textMatchingPresenceSample(true);
	}

	/**
	 * Exercises the wire representation of a search with no optional fields set.
	 *
	 * @return the untranslated search with no locale, scope, empty reason or preparation
	 */
	@Nonnull
	public static TextMatchingExplanation sparse() {
		return new TextMatchingExplanation(List.of(
			new TextSearch(1, "filterBy › textMatches[1]", "amber", null, null, false,
				SearchOutcome.NOT_TRANSLATED, null, null)
		));
	}

	/**
	 * Exercises absent fields inside preparation, empty lists and a composed lift with no counts.
	 *
	 * @return searches with and without preparation and expansion rows with and without a lift
	 */
	@Nonnull
	public static TextMatchingExplanation sparseWithPreparation() {
		final WordVariant variant = new WordVariant(0, VariantLane.ANALYZED, "coat", null, null, List.of());
		final TermExpansion ownRow = new TermExpansion(
			0, "coat", FulltextTermExactness.EXACT, 0, 1L, List.of(0), TermFate.KEPT, null, 0
		);
		final TermExpansion composedRow = new TermExpansion(
			0, "cost", FulltextTermExactness.FUZZY, 1, 0L, List.of(1), TermFate.CUT_BY_BUDGET,
			new TermLift(null, null), 0
		);
		final SearchPreparation preparation = new SearchPreparation(
			List.of(
				new SearchGroup(0, List.of("english"), null, null),
				new SearchGroup(1, List.of("english"), "categories", Scope.LIVE)
			),
			List.of(
				new SearchPlace(0, 0, FulltextFieldKind.ATTRIBUTE, null, "title", null),
				new SearchPlace(1, 1, FulltextFieldKind.ATTRIBUTE, null, "name", null)
			),
			List.of(
				new QueryWord(0, "coat", 0, 4, false, List.of(), List.of(
					new WordInGroup(
						0, List.of(WordOutcome.SEARCHED), List.of(variant), List.of(ownRow), List.of(), List.of()
					),
					new WordInGroup(
						1, List.of(WordOutcome.SEARCHED), List.of(variant), List.of(composedRow), List.of(), List.of()
					)
				)),
				new QueryWord(1, "and", 5, 8, false, List.of(), List.of(
					new WordInGroup(0, List.of(WordOutcome.CHAIN_EMPTY), List.of(), List.of(), List.of(), List.of())
				)),
				new QueryWord(2, "of", 9, 11, false, List.of(), List.of())
			),
			List.of(new BudgetPass(BudgetUnit.POSTINGS, 10L, 1L, BudgetStop.WITHIN_LIMIT, null, null))
		);
		return new TextMatchingExplanation(List.of(
			new TextSearch(0, "filterBy › textMatches[0]", "coat and of", null, Scope.LIVE, false,
				SearchOutcome.PREPARED, null, preparation),
			sparse().searches().getFirst(),
			new TextSearch(2, "filterBy › textMatches[2]", " ", null, Scope.LIVE, false,
				SearchOutcome.PREPARED, null, new SearchPreparation(List.of(), List.of(), List.of(), List.of()))
		));
	}

	/**
	 * Builds the same complete structure for distinct and default scalar values.
	 *
	 * @param zeroes whether to use wire defaults for the present nullable scalars
	 * @return populated searches with nullable scalars selected by the argument
	 */
	@Nonnull
	private static TextMatchingExplanation textMatchingPresenceSample(boolean zeroes) {
		final Scope scope = zeroes ? Scope.LIVE : Scope.ARCHIVED;
		final List<WordVariant> ownVariants = List.of(
			new WordVariant(6, VariantLane.ANALYZED, "unlisted", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(7, VariantLane.SURFACE_FORM, "jackets", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(8, VariantLane.ANALYZED, "coat",
				zeroes ? FulltextVariantOrigin.WORD : FulltextVariantOrigin.SYNONYM, null,
				List.of("coats", "overcoats"))
		);
		final List<WordVariant> composedVariants = List.of(
			new WordVariant(9, VariantLane.ANALYZED, "unlisted", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(10, VariantLane.FRAGMENT, "wome", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(11, VariantLane.SURFACE_FORM, "unused", FulltextVariantOrigin.WORD, null, List.of()),
			new WordVariant(12, VariantLane.ANALYZED, "women",
				zeroes ? FulltextVariantOrigin.WORD : FulltextVariantOrigin.STEM, !zeroes, List.of()),
			new WordVariant(71, VariantLane.FRAGMENT, "wear", FulltextVariantOrigin.WORD, null, List.of())
		);
		final TermLift lift = new TermLift(zeroes ? 0L : 3_000_000_201L, zeroes ? 0L : 3_000_000_202L);
		final WordInGroup ownWord = new WordInGroup(
			38, List.of(WordOutcome.SEARCHED, WordOutcome.KEPT_FOR_COMPLETION, WordOutcome.STOP_WORD), ownVariants,
			List.of(
				new TermExpansion(16, "jacket", FulltextTermExactness.EXACT, 17, 3_000_000_101L,
					List.of(40, 41), TermFate.KEPT, null, 1),
				new TermExpansion(20, "cost", FulltextTermExactness.FUZZY, 21, 3_000_000_102L,
					List.of(40, 41), TermFate.CUT_BY_BUDGET, null, 2)
			),
			List.of(
				new OmittedTerms(TermFate.COMPLETION_WITHDRAWN, 24),
				new OmittedTerms(TermFate.EXACT_PART_DROP, 75)
			),
			List.of(
				new CapOutcome(25, FulltextTermExactness.FUZZY, 26, 27, 28),
				new CapOutcome(76, FulltextTermExactness.PREFIX, 77, 78, 79)
			)
		);
		final WordInGroup composedWord = new WordInGroup(
			39, List.of(WordOutcome.SEARCHED, WordOutcome.KEPT_FOR_COMPLETION, WordOutcome.CHAIN_EMPTY),
			composedVariants,
			List.of(
				new TermExpansion(30, "womens", FulltextTermExactness.PREFIX, 31, 3_000_000_103L,
					List.of(42, 43), TermFate.KEPT, lift, 3),
				new TermExpansion(73, "wore", FulltextTermExactness.FUZZY, 74, 3_000_000_104L,
					List.of(42, 43), TermFate.CUT_BY_BUDGET, new TermLift(null, null), 4)
			),
			List.of(),
			List.of(
				new CapOutcome(34, FulltextTermExactness.PREFIX, 35, 36, 37),
				new CapOutcome(80, FulltextTermExactness.FUZZY, 81, 82, 83)
			)
		);
		final SearchPreparation preparation = new SearchPreparation(
			List.of(
				new SearchGroup(38, List.of("english", "englishAlias"), null, null),
				new SearchGroup(39, List.of("synonymsThenEnglish", "synonymsThenEnglishAlias"),
					zeroes ? "" : "categories", scope)
			),
			List.of(
				new SearchPlace(40, 38, FulltextFieldKind.ATTRIBUTE, null, "title", null),
				new SearchPlace(41, 38, FulltextFieldKind.ASSOCIATED_DATA, null, "description", null),
				new SearchPlace(46, 38, FulltextFieldKind.REFERENCE_ATTRIBUTE, zeroes ? "" : "topics", "label",
					zeroes ? SkipReason.NO_INDEX : SkipReason.OUTDATED),
				new SearchPlace(42, 39, FulltextFieldKind.ATTRIBUTE, null, "name", null),
				new SearchPlace(43, 39, FulltextFieldKind.ATTRIBUTE, null, "heading", null)
			),
			List.of(
				new QueryWord(44, "two-coats", 45, 54, false,
					List.of(new WordPart("two", 47, 48), new WordPart("coats", 49, 53)),
					List.of(ownWord, new WordInGroup(39,
						List.of(WordOutcome.STOP_WORD, WordOutcome.CHAIN_EMPTY, WordOutcome.WITHDRAWN),
						List.of(), List.of(), List.of(), List.of()))),
				new QueryWord(55, "wear-wome", 56, 91, true,
					List.of(new WordPart("wear", 57, 59), new WordPart("wome", 87, 90)),
					List.of(composedWord, new WordInGroup(38,
						List.of(WordOutcome.WITHDRAWN, WordOutcome.CHAIN_EMPTY, WordOutcome.STOP_WORD),
						List.of(), List.of(), List.of(), List.of())))
			),
			List.of(
				new BudgetPass(
					BudgetUnit.TARGET_AND_OWNER_POSTINGS, 3_000_000_303L, 3_000_000_301L,
					BudgetStop.RESERVATION_OVER_LIMIT, new FirstCut(63, 64, 65, "cost"),
					new LiftingWork(66, 67, 3_000_000_401L, 3_000_000_402L, 3_000_000_403L)
				),
				new BudgetPass(
					BudgetUnit.POSTINGS, 3_000_000_304L, 3_000_000_302L, BudgetStop.WITHIN_LIMIT, null, null
				)
			)
		);
		return new TextMatchingExplanation(List.of(
			new TextSearch(4, "filterBy › textMatches[0]", "two-coats wear-wome", Locale.forLanguageTag("cs-CZ"), scope,
				true, SearchOutcome.PREPARED, null, preparation),
			new TextSearch(5, "filterBy › textMatches[1]", "amber", Locale.forLanguageTag("cs-CZ"), scope,
				false, SearchOutcome.MATCHES_NOTHING,
				zeroes ? EmptyReason.LOCALE_NOT_IN_SCHEMA : EmptyReason.NO_SEARCHABLE_PLACE, null)
		));
	}
}
