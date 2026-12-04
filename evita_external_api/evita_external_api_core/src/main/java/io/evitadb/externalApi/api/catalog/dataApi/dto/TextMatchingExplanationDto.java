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

package io.evitadb.externalApi.api.catalog.dataApi.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

/**
 * How the executed query prepared the text searches in its main filter. The DTO defines the published names and
 * nullability independently of the engine record.
 *
 * Every record of the tree carries its own `@JsonInclude(NON_NULL)`, so Jackson serialization, which REST uses,
 * leaves out each `null` component instead of writing `null`.
 *
 * @param searches searches ordered by source and then by scope declaration order. Each occurrence has one entry per
 *                 owner scope, or one entry without a scope if index selection proved the query empty or the plan did
 *                 not translate it. Empty when no text was searched
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TextMatchingExplanationDto(@Nonnull List<TextSearchDto> searches) {

	/**
	 * Converts the recorded text-matching explanation.
	 *
	 * @param explanation record to publish for a query, or `null` when this step has no record
	 * @return the ordered text searches, or `null` when the source has no record
	 */
	@Nullable
	public static TextMatchingExplanationDto from(@Nullable TextMatchingExplanation explanation) {
		if (explanation == null) {
			return null;
		}
		return new TextMatchingExplanationDto(
			explanation.searches().stream().map(TextSearchDto::from).toList()
		);
	}

	/**
	 * One text search occurrence in an owner scope, or a single scopeless entry when index selection proved the query
	 * empty or the plan did not translate it.
	 *
	 * @param source zero-based occurrence ID in filter order. Searches for the same occurrence share it
	 * @param path constraint names from the filter root to the occurrence, separated by ` › `. Repeated sibling names
	 *             include their zero-based index as `[n]`
	 * @param text original text supplied to the search
	 * @param locale main query locale as a BCP 47 language tag, shared by every search. Null when the query has no
	 *               locale
	 * @param scope owner scope being prepared. Null for the single entry of a `NO_DATA` or `NOT_TRANSLATED` occurrence
	 * @param negated whether an odd number of `not` constraints enclose the occurrence. Own text can still score under
	 *                negation. Text under odd negation inside a reference filter gives owners no positive row score
	 * @param outcome state reached while preparing this occurrence
	 * @param emptyReason reason for `MATCHES_NOTHING`, including exits before preparation. Null for every other outcome
	 * @param preparation details of the search preparation. Null when no detail was recorded, including exits before
	 *                    preparation and outcomes `NOT_TRANSLATED`, `NO_DATA` and `DETAIL_UNAVAILABLE`
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TextSearchDto(
		int source,
		@Nonnull String path,
		@Nonnull String text,
		@Nullable String locale,
		@Nullable Scope scope,
		boolean negated,
		@Nonnull SearchOutcome outcome,
		@Nullable EmptyReason emptyReason,
		@Nullable SearchPreparationDto preparation
	) {

		/**
		 * Converts the recorded text search.
		 *
		 * @param search occurrence and owner scope recorded by the query
		 * @return the converted occurrence with the locale as a language tag
		 */
		@Nonnull
		public static TextSearchDto from(@Nonnull TextSearch search) {
			final Locale locale = search.locale();
			return new TextSearchDto(
				search.source(),
				search.path(),
				search.text(),
				locale == null ? null : locale.toLanguageTag(),
				search.scope(),
				search.negated(),
				search.outcome(),
				search.emptyReason(),
				SearchPreparationDto.from(search.preparation())
			);
		}
	}

	/**
	 * Execution groups, field views, word analysis and retention work recorded for one search.
	 *
	 * @param groups execution groups in preparation order
	 * @param places searched and skipped field views in group and field order
	 * @param words words in the original order of the shared split, including dropped words
	 * @param budget term retention passes in execution order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SearchPreparationDto(
		@Nonnull List<SearchGroupDto> groups,
		@Nonnull List<SearchPlaceDto> places,
		@Nonnull List<QueryWordDto> words,
		@Nonnull List<BudgetPassDto> budget
	) {

		/**
		 * Converts the recorded search preparation.
		 *
		 * @param preparation detail recorded while preparing the search, or `null` when unavailable
		 * @return groups, places, words and passes in recorded order, or `null` when no detail was recorded
		 */
		@Nullable
		public static SearchPreparationDto from(@Nullable SearchPreparation preparation) {
			if (preparation == null) {
				return null;
			}
			return new SearchPreparationDto(
				preparation.groups().stream().map(SearchGroupDto::from).toList(),
				preparation.places().stream().map(SearchPlaceDto::from).toList(),
				preparation.words().stream().map(QueryWordDto::from).toList(),
				preparation.budget().stream().map(BudgetPassDto::from).toList()
			);
		}
	}

	/**
	 * Places that share one expansion and cap per word. Each target scope of a composed reference is a separate
	 * execution source.
	 *
	 * @param group zero-based group ID within this search
	 * @param analyzers distinct analyzer names in field order
	 * @param through name of the composing reference. Null when the group searches the owner's own fields
	 * @param targetScope scope of the composing reference's target. Null when the group searches the owner's own fields
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SearchGroupDto(
		int group,
		@Nonnull List<String> analyzers,
		@Nullable String through,
		@Nullable Scope targetScope
	) {

		/**
		 * Converts the recorded execution group.
		 *
		 * @param group group and analyzer names for the places expanded together
		 * @return the group ID, analyzers and any composing target
		 */
		@Nonnull
		public static SearchGroupDto from(@Nonnull SearchGroup group) {
			return new SearchGroupDto(
				group.group(),
				group.analyzers(),
				group.through(),
				group.targetScope()
			);
		}
	}

	/**
	 * One field view considered for the group's expansion.
	 *
	 * @param place zero-based place ID within the source occurrence. Views of the same logical place share it
	 * @param group zero-based group ID within this search
	 * @param kind kind of entity data that holds the indexed text
	 * @param reference reference that owns the reference attribute. Null for other kinds of fields
	 * @param name schema name of the searched or skipped field
	 * @param skipped reason this view was skipped. Null when it was searched
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SearchPlaceDto(
		int place,
		int group,
		@Nonnull FulltextFieldKind kind,
		@Nullable String reference,
		@Nonnull String name,
		@Nullable SkipReason skipped
	) {

		/**
		 * Converts the recorded search place.
		 *
		 * @param place field view considered for the expansion
		 * @return the field identity and its recorded skip reason
		 */
		@Nonnull
		public static SearchPlaceDto from(@Nonnull SearchPlace place) {
			return new SearchPlaceDto(
				place.place(),
				place.group(),
				place.kind(),
				place.reference(),
				place.name(),
				place.skipped()
			);
		}
	}

	/**
	 * One word of the shared split, including words dropped during preparation.
	 *
	 * @param word zero-based position in the shared split, counting dropped words
	 * @param text original spelling in the NFC-normalized search text
	 * @param startOffset inclusive UTF-16 offset in the NFC-normalized search text
	 * @param endOffset exclusive UTF-16 offset in the NFC-normalized search text
	 * @param unfinished whether the search applied its unfinished-word policy to this word
	 * @param parts pieces of a split word in text order
	 * @param groups outcomes for groups with current places, in group order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record QueryWordDto(
		int word,
		@Nonnull String text,
		int startOffset,
		int endOffset,
		boolean unfinished,
		@Nonnull List<WordPartDto> parts,
		@Nonnull List<WordInGroupDto> groups
	) {

		/**
		 * Converts the recorded query word.
		 *
		 * @param word word from the shared split
		 * @return the word offsets, parts and group outcomes
		 */
		@Nonnull
		public static QueryWordDto from(@Nonnull QueryWord word) {
			return new QueryWordDto(
				word.word(),
				word.text(),
				word.startOffset(),
				word.endOffset(),
				word.unfinished(),
				word.parts().stream().map(WordPartDto::from).toList(),
				word.groups().stream().map(WordInGroupDto::from).toList()
			);
		}
	}

	/**
	 * One piece of an original word that the analysis split.
	 *
	 * @param text original spelling of the part in the NFC-normalized search text
	 * @param startOffset inclusive UTF-16 offset in the NFC-normalized search text
	 * @param endOffset exclusive UTF-16 offset in the NFC-normalized search text
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record WordPartDto(
		@Nonnull String text,
		int startOffset,
		int endOffset
	) {

		/**
		 * Converts the recorded word part.
		 *
		 * @param part piece of the original word
		 * @return the spelling and UTF-16 offsets of the piece
		 */
		@Nonnull
		public static WordPartDto from(@Nonnull WordPart part) {
			return new WordPartDto(
				part.text(),
				part.startOffset(),
				part.endOffset()
			);
		}
	}

	/**
	 * The original word and its parts as prepared in one group that had a current place.
	 *
	 * @param group zero-based group ID within this search
	 * @param outcomes outcome of the original word at index zero, followed by the outcome of part k at index k
	 * @param variants inputs to expansion in part order and then lane order
	 * @param expansions all exact rows followed by the listed inexact rows. Each row points to its witnessing input in
	 *                   `variants`
	 * @param omitted counts of unlisted inexact rows by fate, in fate declaration order
	 * @param cap counts for the bounded expansion legs that ran, in part and leg order
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record WordInGroupDto(
		int group,
		@Nonnull List<WordOutcome> outcomes,
		@Nonnull List<WordVariantDto> variants,
		@Nonnull List<TermExpansionDto> expansions,
		@Nonnull List<OmittedTermsDto> omitted,
		@Nonnull List<CapOutcomeDto> cap
	) {

		/**
		 * Converts the recorded word in an execution group.
		 *
		 * @param wordInGroup outcomes and expansion evidence for one group
		 * @return the recorded outcomes, variants, expansions and counts
		 */
		@Nonnull
		public static WordInGroupDto from(@Nonnull WordInGroup wordInGroup) {
			return new WordInGroupDto(
				wordInGroup.group(),
				wordInGroup.outcomes(),
				wordInGroup.variants().stream().map(WordVariantDto::from).toList(),
				wordInGroup.expansions().stream().map(TermExpansionDto::from).toList(),
				wordInGroup.omitted().stream().map(OmittedTermsDto::from).toList(),
				wordInGroup.cap().stream().map(CapOutcomeDto::from).toList()
			);
		}
	}

	/**
	 * One query input to the expansion of a typed word or part.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param lane analysis lane that supplied the input to expansion
	 * @param term query-side term passed to the expansion walk
	 * @param from how the input was produced. Null when its origin is unavailable
	 * @param unchanged whether a stem equals its normalized input. Null when inapplicable or unavailable
	 * @param synonymSpellings spellings recorded when a synonym was emitted. Empty outside analyzed variants
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record WordVariantDto(
		int part,
		@Nonnull VariantLane lane,
		@Nonnull String term,
		@Nullable FulltextVariantOrigin from,
		@Nullable Boolean unchanged,
		@Nonnull List<String> synonymSpellings
	) {

		/**
		 * Converts the recorded expansion input.
		 *
		 * @param variant query input that reached the expansion walk
		 * @return the recorded term, analysis lane and origin
		 */
		@Nonnull
		public static WordVariantDto from(@Nonnull WordVariant variant) {
			return new WordVariantDto(
				variant.part(),
				variant.lane(),
				variant.term(),
				variant.from(),
				variant.unchanged(),
				variant.synonymSpellings()
			);
		}
	}

	/**
	 * One expanded stem and its field views in a part of a word.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param term dictionary stem selected by an expansion leg
	 * @param kind whether the stem was selected as an exact, prefix or fuzzy match
	 * @param distance edit distance from the input that witnessed this match
	 * @param documents sum of the views' posting counts. It bounds the number of distinct documents in the searched
	 *                  index, which is the target index for a composed row
	 * @param places source-local place IDs of the field views
	 * @param fate outcome of the stem. It is kept if any field view reached the formula
	 * @param lift owner count and budget charge of a composed row, which can both be null. The lift itself is null for
	 *             a row from the owner's own fields
	 * @param variant zero-based index into the group's `variants` of the input that witnessed the row's match kind and
	 *                distance
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TermExpansionDto(
		int part,
		@Nonnull String term,
		@Nonnull FulltextTermExactness kind,
		int distance,
		long documents,
		@Nonnull List<Integer> places,
		@Nonnull TermFate fate,
		@Nullable TermLiftDto lift,
		int variant
	) {

		/**
		 * Converts the recorded term expansion.
		 *
		 * @param expansion selected stem and the views that reached it
		 * @return the expanded row with its witnessing input index and any lift
		 */
		@Nonnull
		public static TermExpansionDto from(@Nonnull TermExpansion expansion) {
			return new TermExpansionDto(
				expansion.part(),
				expansion.term(),
				expansion.kind(),
				expansion.distance(),
				expansion.documents(),
				expansion.places(),
				expansion.fate(),
				TermLiftDto.from(expansion.lift()),
				expansion.variant()
			);
		}
	}

	/**
	 * Owner count and budget charge of a composed row, using each view's latest pass.
	 *
	 * @param owners sum of the distinct owners within each view. Null unless every view was lifted. Zero means the row
	 *               cannot witness a match
	 * @param charge budget charge for lifting in target-plus-owner postings, including reused costs and costs incurred
	 *               before refusal. Null if no view was handed to the lifter
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TermLiftDto(
		@Nullable Long owners,
		@Nullable Long charge
	) {

		/**
		 * Converts the recorded term lift.
		 *
		 * @param lift lift recorded for a composed row, or `null` for an own row
		 * @return the recorded owner count and budget charge, or `null` for an own row
		 */
		@Nullable
		public static TermLiftDto from(@Nullable TermLift lift) {
			if (lift == null) {
				return null;
			}
			return new TermLiftDto(
				lift.owners(),
				lift.charge()
			);
		}
	}

	/**
	 * Number of inexact rows of a given fate beyond the listing limit.
	 *
	 * @param fate outcome shared by the unlisted stems in this count
	 * @param count positive number of unlisted stems with that fate
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record OmittedTermsDto(
		@Nonnull TermFate fate,
		int count
	) {

		/**
		 * Converts the recorded omission count.
		 *
		 * @param omitted unlisted row count for one fate
		 * @return the fate and its omitted count
		 */
		@Nonnull
		public static OmittedTermsDto from(@Nonnull OmittedTerms omitted) {
			return new OmittedTermsDto(
				omitted.fate(),
				omitted.count()
			);
		}
	}

	/**
	 * Counts from a bounded expansion leg for one part of a word.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param leg bounded expansion leg that supplied these counts (prefix or fuzzy)
	 * @param kept number of distinct stems selected by this leg
	 * @param dropped number of distinct stems offered to a field heap of this leg that the leg did not select
	 * @param limit configured maximum number of distinct stems for this leg
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CapOutcomeDto(
		int part,
		@Nonnull FulltextTermExactness leg,
		int kept,
		int dropped,
		int limit
	) {

		/**
		 * Converts the recorded cap outcome.
		 *
		 * @param cap counts from one bounded expansion leg
		 * @return the cap, selection and drop counts for the leg
		 */
		@Nonnull
		public static CapOutcomeDto from(@Nonnull CapOutcome cap) {
			return new CapOutcomeDto(
				cap.part(),
				cap.leg(),
				cap.kept(),
				cap.dropped(),
				cap.limit()
			);
		}
	}

	/**
	 * Summary of one term retention pass, including the pass with lifting for composed searches.
	 *
	 * @param unit unit of work priced by this pass
	 * @param limit inclusive allowance in the work unit of this pass
	 * @param reserved work reserved for exact terms before pricing any inexact terms, in the work unit of this pass
	 * @param stop whether all inexact stems fit and, if they did not, what stopped admission
	 * @param firstCut first stem the pass cut. Null when the pass cut none
	 * @param lifting work performed lifting field views during this pass. Null for a postings-only pass
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record BudgetPassDto(
		@Nonnull BudgetUnit unit,
		long limit,
		long reserved,
		@Nonnull BudgetStop stop,
		@Nullable FirstCutDto firstCut,
		@Nullable LiftingWorkDto lifting
	) {

		/**
		 * Converts the recorded budget pass.
		 *
		 * @param pass retention pass and its recorded budget
		 * @return the allowance, reservation, stopping point and any lifting work
		 */
		@Nonnull
		public static BudgetPassDto from(@Nonnull BudgetPass pass) {
			return new BudgetPassDto(
				pass.unit(),
				pass.limit(),
				pass.reserved(),
				pass.stop(),
				FirstCutDto.from(pass.firstCut()),
				LiftingWorkDto.from(pass.lifting())
			);
		}
	}

	/**
	 * Work performed lifting field views in one retention pass, including refused attempts.
	 *
	 * @param attempts number of field views handed to the lifter
	 * @param reused number of attempts that reused a previous lift and performed no reads
	 * @param targetsRead number of target IDs read, including targets whose owners were cached
	 * @param ownerLookups number of targets whose owners had to be looked up
	 * @param ownerPostings number of owner IDs read while combining partitions, hashing and projecting postings
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record LiftingWorkDto(
		int attempts,
		int reused,
		long targetsRead,
		long ownerLookups,
		long ownerPostings
	) {

		/**
		 * Converts the recorded lifting work.
		 *
		 * @param lifting work recorded during a lifting pass, or `null` for a postings-only pass
		 * @return the recorded lifting counts, or `null` for a postings-only pass
		 */
		@Nullable
		public static LiftingWorkDto from(@Nullable LiftingWork lifting) {
			if (lifting == null) {
				return null;
			}
			return new LiftingWorkDto(
				lifting.attempts(),
				lifting.reused(),
				lifting.targetsRead(),
				lifting.ownerLookups(),
				lifting.ownerPostings()
			);
		}
	}

	/**
	 * Position and identity of the first stem cut by a retention pass.
	 *
	 * @param word zero-based original word position in the shared split
	 * @param group zero-based execution group ID within the search
	 * @param part zero for the original word or k for its kth part
	 * @param term dictionary stem that the pass cut first
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record FirstCutDto(
		int word,
		int group,
		int part,
		@Nonnull String term
	) {

		/**
		 * Converts the recorded first cut.
		 *
		 * @param cut first cut recorded for the pass, or `null` when no stem was cut
		 * @return the cut stem and its position, or `null` when no stem was cut
		 */
		@Nullable
		public static FirstCutDto from(@Nullable FirstCut cut) {
			if (cut == null) {
				return null;
			}
			return new FirstCutDto(
				cut.word(),
				cut.group(),
				cut.part(),
				cut.term()
			);
		}
	}
}
