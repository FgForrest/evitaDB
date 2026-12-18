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

import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;
import java.util.Locale;

/**
 * Describes how the executed plan prepared the `textMatches` occurrences of its main filter.
 *
 * @param searches searches in source id order and then in scope declaration order, empty when there is no text: one
 *                 search for each owner scope the occurrence was bound in, or a single search without a scope when
 *                 index selection proved the query empty or the plan never translated the occurrence
 */
public record TextMatchingExplanation(@Nonnull List<TextSearch> searches) implements Serializable {

	/**
	 * Freezes the ordered searches for publication.
	 *
	 * @param searches searches of the executed plan
	 */
	public TextMatchingExplanation {
		searches = List.copyOf(searches);
	}

	/**
	 * Renders each search with its recorded preparation, term expansions and budget passes.
	 *
	 * @return the search lines, or `no text searched` for an empty record
	 */
	@Nonnull
	@Override
	public String toString() {
		if (this.searches.isEmpty()) {
			return "no text searched";
		}
		final StringBuilder result = new StringBuilder(128 * this.searches.size());
		for (final TextSearch search : this.searches) {
			if (!result.isEmpty()) {
				result.append('\n');
			}
			result.append("textMatches(").append(EvitaDataTypes.formatValue(search.text())).append(") · source ")
				.append(search.source());
			if (search.locale() != null) {
				result.append(" · ").append(search.locale().toLanguageTag());
			}
			if (search.scope() != null) {
				result.append(" · ").append(search.scope());
			}
			if (search.negated()) {
				result.append(" · negated");
			}
			result.append(" · ").append(search.outcome());
			if (search.emptyReason() != null) {
				result.append(" (").append(search.emptyReason()).append(')');
			}
			result.append("\npath: ").append(search.path());
			final SearchPreparation preparation = search.preparation();
			if (preparation != null) {
				appendPlaces(result, preparation.groups(), preparation.places());
				for (final QueryWord word : preparation.words()) {
					appendWord(result, word, preparation.places());
				}
				for (final BudgetPass pass : preparation.budget()) {
					appendBudget(result, pass);
				}
			}
		}
		return result.toString();
	}

	/**
	 * Appends the place counts and field labels for each execution group.
	 *
	 * @param result text of the record being built
	 * @param groups execution groups, in preparation order
	 * @param places all current and skipped place entries, including views sharing the same id
	 */
	private static void appendPlaces(
		@Nonnull StringBuilder result, @Nonnull List<SearchGroup> groups, @Nonnull List<SearchPlace> places
	) {
		result.append("\nplaces: ").append(places.size());
		if (places.size() == 1) {
			result.append(" place");
		}
		result.append(" in ");
		appendCount(result, groups.size(), "group");
		for (final SearchGroup group : groups) {
			final List<SearchPlace> inGroup = places.stream().filter(place -> place.group() == group.group()).toList();
			result.append("\ngroup ").append(group.group()).append(" · analyzer ")
				.append(String.join(", ", group.analyzers()));
			if (group.through() != null) {
				result.append(" · through ").append(group.through()).append(" · target ").append(group.targetScope());
			}
			result.append(" · ");
			appendCount(result, inGroup.size(), "place");
			boolean first = true;
			for (final SearchPlace place : inGroup) {
				if (place.skipped() == null) {
					result.append(first ? "\n  " : ", ").append(placeLabel(place));
					first = false;
				}
			}
			for (final SearchPlace place : inGroup) {
				if (place.skipped() != null) {
					result.append("\n  ").append(placeLabel(place)).append(": SKIPPED (").append(place.skipped())
						.append(')');
				}
			}
		}
	}

	/**
	 * Appends a count and the corresponding singular or plural label.
	 *
	 * @param result text of the record being built
	 * @param count number of entries
	 * @param label singular label
	 */
	private static void appendCount(@Nonnull StringBuilder result, int count, @Nonnull String label) {
		result.append(count).append(' ').append(label);
		if (count != 1) {
			result.append('s');
		}
	}

	/**
	 * Provides a field label qualified according to the kind of entity data.
	 *
	 * @param place place whose label will be rendered
	 * @return the place's display label
	 */
	@Nonnull
	private static String placeLabel(@Nonnull SearchPlace place) {
		return switch (place.kind()) {
			case ATTRIBUTE -> place.name();
			case ASSOCIATED_DATA -> place.name() + " (associated data)";
			case REFERENCE_ATTRIBUTE -> place.reference() + "." + place.name();
		};
	}

	/**
	 * Appends one original word, its split parts and the outcomes of each applicable execution group.
	 *
	 * @param result text of the record being built
	 * @param word word of the shared split
	 * @param places places whose names the expansion lines use
	 */
	private static void appendWord(
		@Nonnull StringBuilder result, @Nonnull QueryWord word, @Nonnull List<SearchPlace> places
	) {
		result.append("\nword ").append(word.word() + 1).append(" \"").append(word.text());
		if (word.unfinished()) {
			result.append('…');
		}
		result.append('"');
		if (!word.parts().isEmpty()) {
			result.append(" · parts ");
			for (int i = 0; i < word.parts().size(); i++) {
				if (i > 0) {
					result.append(", ");
				}
				result.append('"').append(word.parts().get(i).text()).append('"');
			}
		}
		result.append(wordSuffix(word.groups()));
		for (final WordInGroup group : word.groups()) {
			result.append("\n  group ").append(group.group()).append(": ").append(group.outcomes().get(0));
			for (int i = 1; i < group.outcomes().size(); i++) {
				result.append(" · part ").append(i).append(' ').append(group.outcomes().get(i));
			}
			appendVariants(result, group.variants());
			appendExpansions(result, group, places);
		}
	}

	/**
	 * Appends one variant line for each expanded part of a word in a group.
	 * @param result text of the record being built
	 * @param variants variants in part order and then lane order
	 */
	private static void appendVariants(@Nonnull StringBuilder result, @Nonnull List<WordVariant> variants) {
		int previousPart = -1;
		for (final WordVariant variant : variants) {
			if (variant.part() != previousPart) {
				result.append("\n    ");
				appendPartPrefix(result, variant.part());
				result.append("variants: ");
				previousPart = variant.part();
			} else {
				result.append(", ");
			}
			appendVariantTerm(result, variant);
			result.append(' ').append(variant.from() == null ? "?" : variant.from().name());
			if (Boolean.TRUE.equals(variant.unchanged())) {
				result.append(" unchanged");
			}
			if (variant.lane() == VariantLane.FRAGMENT) {
				result.append(" (not stemmed)");
			}
			if (!variant.synonymSpellings().isEmpty()) {
				result.append(" (").append(String.join(", ", variant.synonymSpellings())).append(')');
			}
		}
	}

	/**
	 * Appends a query term, preceded by its lane label where the term was used as a surface or fragment.
	 * @param result text of the record being built
	 * @param variant query input to print
	 */
	private static void appendVariantTerm(@Nonnull StringBuilder result, @Nonnull WordVariant variant) {
		result.append(switch (variant.lane()) {
			case ANALYZED -> "";
			case SURFACE_FORM -> "surface ";
			case FRAGMENT -> "fragment ";
		}).append(variant.term());
	}

	/**
	 * Appends the listed terms, omission counts and bounded legs below the word's group line.
	 * @param result text of the record being built
	 * @param group expansion rows and counts of this word in one group
	 * @param places places whose names the expansion lines use
	 */
	private static void appendExpansions(
		@Nonnull StringBuilder result, @Nonnull WordInGroup group, @Nonnull List<SearchPlace> places
	) {
		for (final TermExpansion row : group.expansions()) {
			result.append("\n    ");
			appendPartPrefix(result, row.part());
			result.append(row.kind()).append(' ').append(row.term());
			final WordVariant witness = group.variants().get(row.variant());
			if (witness.lane() != VariantLane.ANALYZED || !row.term().equals(witness.term())) {
				result.append(" ← ");
				appendVariantTerm(result, witness);
			}
			result.append(" d=").append(row.distance())
				.append(' ').append(row.documents()).append(' ').append(row.fate()).append(" · ");
			boolean first = true;
			for (final SearchPlace place : places) {
				if (place.group() == group.group() && row.places().contains(place.place())) {
					result.append(first ? "" : ", ").append(placeLabel(place));
					first = false;
				}
			}
			final TermLift lift = row.lift();
			if (lift != null) {
				if (lift.owners() != null) {
					if (lift.owners() == 0) {
						result.append(" · no owners");
					} else {
						result.append(" · owners ").append(lift.owners());
					}
				}
				if (lift.charge() == null) {
					result.append(" · not lifted");
				} else {
					result.append(" · charge ").append(lift.charge());
				}
			}
		}
		for (int i = 0; i < group.omitted().size(); i++) {
			final OmittedTerms omitted = group.omitted().get(i);
			result.append(i == 0 ? "\n    not listed: " : ", ").append(omitted.count()).append(' ')
				.append(omitted.fate());
		}
		for (final CapOutcome cap : group.cap()) {
			result.append("\n    ");
			appendPartPrefix(result, cap.part());
			result.append(cap.leg()).append(" cap ").append(cap.limit());
			if (cap.kept() == cap.limit()) {
				result.append(" reached (").append(cap.dropped()).append(" dropped)");
			} else {
				result.append(" not reached");
			}
		}
	}

	/**
	 * Prefixes an expansion or cap line of a split word's part with that part's number; the original word's lines
	 * carry no prefix.
	 *
	 * @param result text of the record being built
	 * @param part zero for the original word or k for its kth part
	 */
	private static void appendPartPrefix(@Nonnull StringBuilder result, int part) {
		if (part > 0) {
			result.append("part ").append(part).append(" · ");
		}
	}

	/**
	 * Appends the pricing summary and, when present, the location of the first cut.
	 * @param result text of the record being built
	 * @param pass budget pass in execution order
	 */
	private static void appendBudget(@Nonnull StringBuilder result, @Nonnull BudgetPass pass) {
		result.append("\nbudget: ").append(pass.unit()).append(" · limit ").append(pass.limit())
			.append(" · reserved ").append(pass.reserved()).append(" · ").append(pass.stop());
		final FirstCut cut = pass.firstCut();
		if (cut != null) {
			result.append(" · first cut at word ").append(cut.word() + 1).append(", group ").append(cut.group())
				.append(", part ").append(cut.part()).append(": ").append(cut.term());
		}
		final LiftingWork lifting = pass.lifting();
		if (lifting != null) {
			result.append(" · lifting ").append(lifting.attempts()).append(" attempts, ")
				.append(lifting.reused()).append(" reused, ").append(lifting.targetsRead()).append(" targets read, ")
				.append(lifting.ownerLookups()).append(" owner lookups, ")
				.append(lifting.ownerPostings()).append(" owner postings read");
		}
	}

	/**
	 * Derives the display suffix from the preparation outcomes of the original and its parts.
	 *
	 * @param groups outcomes in each group that had current places
	 * @return suffix including its separator, or an empty string when any outcome still participates
	 */
	@Nonnull
	private static String wordSuffix(@Nonnull List<WordInGroup> groups) {
		if (groups.isEmpty()) {
			return ": not searched";
		}
		boolean withdrawn = false;
		for (final WordInGroup group : groups) {
			for (final WordOutcome outcome : group.outcomes()) {
				if (outcome == WordOutcome.SEARCHED || outcome == WordOutcome.KEPT_FOR_COMPLETION) {
					return "";
				}
				withdrawn |= outcome == WordOutcome.WITHDRAWN;
			}
		}
		return withdrawn ? ": WITHDRAWN" : ": DROPPED";
	}

	/**
	 * One occurrence in an owner scope, or one entry without a scope when no translation took place.
	 * Group ids are local to the search, place ids are local to the source, and word ids are positions in the
	 * shared split, including dropped words. Offsets address the NFC text. The text form numbers words from one.
	 *
	 * @param source occurrence id, counting from 0 in filter order; every search of one occurrence shares it
	 * @param path names of the constraints from the filter root to the occurrence, separated by ` › `; a name that
	 *             siblings share carries its zero-based position among them as `[n]`
	 * @param text original search text
	 * @param locale locale of the main query, the same on every search; null when the query has none
	 * @param scope owner scope of the preparation; null on the single search of an occurrence with outcome
	 *              `NO_DATA` or `NOT_TRANSLATED`
	 * @param negated true when an odd number of `not` containers enclose the occurrence; the flag does not decide
	 *                scoring: own text can still score under a negation, while text under an odd number of `not`
	 *                inside a `referenceHaving` body gives the owners no positive row score
	 * @param outcome state of the preparation for this search
	 * @param emptyReason reason for a recorded `MATCHES_NOTHING` outcome, including exits before preparation,
	 *                    null otherwise
	 * @param preparation detail of the search's preparation, null when no preparation detail was recorded
	 */
	public record TextSearch(
		int source,
		@Nonnull String path,
		@Nonnull String text,
		@Nullable Locale locale,
		@Nullable Scope scope,
		boolean negated,
		@Nonnull SearchOutcome outcome,
		@Nullable EmptyReason emptyReason,
		@Nullable SearchPreparation preparation
	) implements Serializable {
	}

	/**
	 * Recorded preparation detail of one search. The `preparation` component of {@link TextSearch} is null exactly
	 * when no preparation detail was recorded. This covers `NOT_TRANSLATED`, `NO_DATA`, `DETAIL_UNAVAILABLE`,
	 * early exits before the preparation memo, and reuse of a formula memoized without preparation evidence.
	 * Inconsistent preparation data fails the query that requested this record.
	 *
	 * Group ids are zero-based within the search and place ids are zero-based within the source occurrence.
	 * Word ids are zero-based positions in the shared split, including dropped words.
	 *
	 * @param groups execution groups in preparation order
	 * @param places searched and skipped place views in group and field order
	 * @param words words of the shared split in original order
	 * @param budget retention passes of the search in execution order
	 */
	public record SearchPreparation(
		@Nonnull List<SearchGroup> groups,
		@Nonnull List<SearchPlace> places,
		@Nonnull List<QueryWord> words,
		@Nonnull List<BudgetPass> budget
	) implements Serializable {

		/**
		 * Freezes the lists of recorded preparation detail.
		 *
		 * @param groups execution groups in preparation order
		 * @param places searched and skipped place views in group and field order
		 * @param words words of the shared split in original order
		 * @param budget retention passes of the search in execution order
		 */
		public SearchPreparation {
			groups = List.copyOf(groups);
			places = List.copyOf(places);
			words = List.copyOf(words);
			budget = List.copyOf(budget);
		}
	}

	/** What preparing one text occurrence in a scope produced. */
	public enum SearchOutcome {
		/** A preparation exists, independently of whether it matched any entities. */
		PREPARED,
		/** Translation in this scope produced the shared empty formula. */
		MATCHES_NOTHING,
		/** The executed plan never translated the occurrence. */
		NOT_TRANSLATED,
		/** Index selection proved the query empty before translation. */
		NO_DATA,
		/** A nested `entityHaving` or `groupHaving` preparation has no details in this record. */
		DETAIL_UNAVAILABLE
	}

	/** The point at which preparation stopped with an empty formula. */
	public enum EmptyReason {
		/** The owner schema does not declare the query locale. */
		LOCALE_NOT_IN_SCHEMA,
		/** No places supplied an analyzer for the search. */
		NO_SEARCHABLE_PLACE,
		/** The owner scope has no global entity index. */
		NO_ENTITIES_IN_SCOPE,
		/** The owner scope has no fulltext index for the locale and the search has no composed sources. */
		NO_TEXT_IN_LOCALE,
		/** The shared split emitted no words. */
		NO_WORDS,
		/** Every place in the preparation failed the field gate. */
		NO_CURRENT_PLACE,
		/** The analysis and completion gates admitted no words. */
		ALL_WORDS_DROPPED,
		/** The postings budget cut every completion of the sole remaining word. */
		FINAL_WORD_WITHDRAWN
	}

	/** Why a place did not participate in preparation. */
	public enum SkipReason {
		/** The place's collection has no fulltext index for this locale and scope. */
		NO_INDEX,
		/** The index never saw the field or has retired it. */
		UNKNOWN_FIELD,
		/**
		 * The index knows the field, but it no longer matches the current index-chain fingerprint or field-length
		 * pivot.
		 */
		OUTDATED
	}

	/** What preparing one original word or part in one group did. */
	public enum WordOutcome {
		/** The word participated in the search, even if it had no expansions. */
		SEARCHED,
		/** The analysis chain emitted no terms for the word. */
		CHAIN_EMPTY,
		/** The folded spelling was a stop word and no indexed term collided with it. */
		STOP_WORD,
		/** A dropped word stayed in the search for its completions. */
		KEPT_FOR_COMPLETION,
		/** The postings budget cut the last completion of a completion-only word or part. */
		WITHDRAWN
	}

	/**
	 * Places expanded together by one analyzer, sharing one expansion and cap per word.
	 * Each target scope of a composed reference is a separate execution source.
	 *
	 * @param group zero-based id within the search
	 * @param analyzers distinct analyzer names in field order
	 * @param through composing reference name, null for the owner's own fields
	 * @param targetScope scope of the composing reference's target, null for the owner's own fields
	 */
	public record SearchGroup(
		int group, @Nonnull List<String> analyzers, @Nullable String through, @Nullable Scope targetScope
	) implements Serializable {

		/**
		 * Freezes the analyzer names of this group.
		 *
		 * @param group zero-based id within the search
		 * @param analyzers distinct analyzer names in field order
		 * @param through composing reference name, null for the owner's own fields
		 * @param targetScope scope of the target, null for the owner's own fields
		 */
		public SearchGroup {
			analyzers = List.copyOf(analyzers);
		}
	}

	/**
	 * One place within a group's expansion, possibly skipped.
	 *
	 * @param place zero-based id per source, shared by views of the same logical place
	 * @param group zero-based group id within this search
	 * @param kind kind of entity data that holds the text
	 * @param reference reference owning a reference attribute, null for other kinds
	 * @param name name of the field
	 * @param skipped reason the place was skipped, null when it was searched
	 */
	public record SearchPlace(
		int place, int group, @Nonnull FulltextFieldKind kind, @Nullable String reference, @Nonnull String name,
		@Nullable SkipReason skipped
	) implements Serializable {
	}

	/**
	 * One word of the shared split, including words dropped during preparation.
	 *
	 * @param word zero-based position in the shared split, printed from one in the text form
	 * @param text original spelling in the NFC text
	 * @param startOffset inclusive UTF-16 offset in the NFC text
	 * @param endOffset exclusive UTF-16 offset in the NFC text
	 * @param unfinished whether the search applied the unfinished-word policy to this word
	 * @param parts pieces of a split word, in text order
	 * @param groups outcomes in groups that had current places, in group order
	 */
	public record QueryWord(
		int word, @Nonnull String text, int startOffset, int endOffset, boolean unfinished,
		@Nonnull List<WordPart> parts, @Nonnull List<WordInGroup> groups
	) implements Serializable {

		/**
		 * Freezes the parts and group outcomes of a word.
		 *
		 * @param word zero-based position in the shared split
		 * @param text original spelling in the NFC text
		 * @param startOffset inclusive UTF-16 offset in the NFC text
		 * @param endOffset exclusive UTF-16 offset in the NFC text
		 * @param unfinished whether the word takes the unfinished-word policy
		 * @param parts pieces of a split word
		 * @param groups outcomes in groups that had current places
		 */
		public QueryWord {
			parts = List.copyOf(parts);
			groups = List.copyOf(groups);
		}
	}

	/**
	 * One piece of an original word.
	 *
	 * @param text original spelling in the NFC text
	 * @param startOffset inclusive UTF-16 offset in the NFC text
	 * @param endOffset exclusive UTF-16 offset in the NFC text
	 */
	public record WordPart(@Nonnull String text, int startOffset, int endOffset) implements Serializable {
	}

	/**
	 * Preparation of the original word and its parts in one group with a current place.
	 *
	 * @param group zero-based group id within this search
	 * @param outcomes the original's outcome at index zero and the outcome of part k at index k
	 * @param variants query inputs from expanded parts, in part order and then lane order
	 * @param expansions all exact rows followed by the listed inexact rows, each naming its witness in `variants`
	 * @param omitted counts of unlisted inexact rows by fate, in fate declaration order
	 * @param cap counts for the bounded legs that ran, in part and leg order
	 */
	public record WordInGroup(
		int group, @Nonnull List<WordOutcome> outcomes, @Nonnull List<WordVariant> variants,
		@Nonnull List<TermExpansion> expansions, @Nonnull List<OmittedTerms> omitted, @Nonnull List<CapOutcome> cap
	) implements Serializable {

		/**
		 * Freezes the outcomes, variants and expansion lists, refusing a row whose witness is not one of the variants.
		 *
		 * @param group zero-based group id within this search
		 * @param outcomes original outcome followed by the part outcomes
		 * @param variants query inputs in part order and then lane order
		 * @param expansions exact and listed inexact rows
		 * @param omitted counts of unlisted rows
		 * @param cap counts for the bounded legs that ran
		 * @throws EvitaInvalidUsageException when a row's `variant` is not an index into `variants`
		 */
		public WordInGroup {
			outcomes = List.copyOf(outcomes);
			variants = List.copyOf(variants);
			expansions = List.copyOf(expansions);
			omitted = List.copyOf(omitted);
			cap = List.copyOf(cap);
			// the text form prints each row's witness, so a row naming no listed variant would fail only there
			for (int i = 0; i < expansions.size(); i++) {
				final TermExpansion row = expansions.get(i);
				if (row.variant() < 0 || row.variant() >= variants.size()) {
					throw new EvitaInvalidUsageException(
						"Expansion row `" + row.term() + "` in group " + group + " names variant " + row.variant() +
							", but the group lists " + variants.size() + " variants."
					);
				}
			}
		}

		/**
		 * Constructs an entry that lists no variants, as the word outcomes do before
		 * any expansion evidence is attached.
		 * With no variant to name as a witness, it accepts no expansion rows.
		 * @param group zero-based group id within this search
		 * @param outcomes original outcome followed by the part outcomes
		 * @param expansions empty term listing
		 * @param omitted counts of unlisted rows
		 * @param cap counts for the bounded legs that ran
		 * @throws EvitaInvalidUsageException when `expansions` is not empty
		 */
		public WordInGroup(
			int group, @Nonnull List<WordOutcome> outcomes, @Nonnull List<TermExpansion> expansions,
			@Nonnull List<OmittedTerms> omitted, @Nonnull List<CapOutcome> cap
		) {
			this(group, outcomes, List.of(), expansions, omitted, cap);
		}
	}

	/**
	 * One input to the expansion of a typed word or part. Its origin is unavailable when the word analysis chain holds
	 * an extension, which the diagnostic replay does not run. A failed or divergent replay fails the query that
	 * requested this record.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param lane which query analysis supplied the input to expansion
	 * @param term query-side term passed to the walk
	 * @param from how the input was produced, null when its origin is unavailable
	 * @param unchanged whether a stem equals its normalized input, null when inapplicable or unavailable
	 * @param synonymSpellings spellings marked at synonym emission, empty outside analyzed variants
	 */
	public record WordVariant(
		int part, @Nonnull VariantLane lane, @Nonnull String term, @Nullable FulltextVariantOrigin from,
		@Nullable Boolean unchanged, @Nonnull List<String> synonymSpellings
	) implements Serializable {

		/**
		 * Freezes the synonym spellings.
		 * @param part zero for the original word or k for its kth part
		 * @param lane expansion input lane
		 * @param term query-side term passed to the walk
		 * @param from origin of the input, null when unavailable
		 * @param unchanged whether a stem equals its normalized input, null when inapplicable or unavailable
		 * @param synonymSpellings spellings marked at synonym emission, empty outside analyzed variants
		 */
		public WordVariant {
			synonymSpellings = List.copyOf(synonymSpellings);
		}
	}

	/** The three kinds of query input supplied to expansion. */
	public enum VariantLane {
		/** A term from the query word chain. */
		ANALYZED,
		/** A query surface form used to search the surface-form lane. */
		SURFACE_FORM,
		/** An unstemmed fragment of the unfinished word or part. */
		FRAGMENT
	}

	/**
	 * One expanded stem and its field views in a part of a word.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param term stem selected by an expansion leg
	 * @param kind exact, prefix or fuzzy match
	 * @param distance edit distance of the match
	 * @param documents sum of the views' posting counts in the searched index, which is the target index for a
	 *                  composed row, an upper bound on the number of distinct documents in that index
	 * @param places source-local ids of the views
	 * @param fate outcome of the stem, kept if any field view reached the formula
	 * @param lift owner cardinality and charge of a composed row, null for an own row
	 * @param variant index of the input witnessing the row's class and distance in the group's variants
	 */
	public record TermExpansion(
		int part, @Nonnull String term, @Nonnull FulltextTermExactness kind, int distance, long documents,
		@Nonnull List<Integer> places, @Nonnull TermFate fate, @Nullable TermLift lift, int variant
	) implements Serializable {

		/**
		 * Freezes the source-local place ids.
		 *
		 * @param part zero for the original word or k for its kth part
		 * @param term stem selected by an expansion leg
		 * @param kind exact, prefix or fuzzy match
		 * @param distance edit distance of the match
		 * @param documents sum of the views' posting counts in the searched index, which is the target index for a
		 *                  composed row
		 * @param places source-local ids of the views
		 * @param fate outcome of the stem
		 * @param lift owner cardinality and charge of a composed row, null for an own row
		 * @param variant index of the witnessing query input in the group's variants
		 */
		public TermExpansion {
			places = List.copyOf(places);
		}
	}

	/**
	 * Lifted cardinality and budget charge of a composed row, using each view's latest pass.
	 *
	 * @param owners sum of the distinct owners within each view, null unless every view was lifted. Zero means the
	 *               row cannot witness a match.
	 * @param charge sum of the target-plus-owner postings charged for lifts, including memoized cost and the cost
	 *               reached at refusal. Null if no view was handed to the lifter.
	 */
	public record TermLift(@Nullable Long owners, @Nullable Long charge) implements Serializable {
	}

	/** What happened to a stem after its expansion leg selected it. */
	public enum TermFate {
		/** A view of the stem is present in the final formula. */
		KEPT,
		/** The last budget pass to price the word cut the stem. */
		CUT_BY_BUDGET,
		/** The batch was removed because it had no qualifying completion. */
		COMPLETION_WITHDRAWN,
		/** Every view of the inexact original was matched exactly by a part in the same field. */
		EXACT_PART_DROP
	}

	/**
	 * Count of inexact rows of one fate outside the listing limit.
	 *
	 * @param fate outcome of the unlisted stems
	 * @param count positive number of unlisted stems with that fate
	 */
	public record OmittedTerms(@Nonnull TermFate fate, int count) implements Serializable {
	}

	/**
	 * Counts from a bounded leg for one part of a word.
	 *
	 * @param part zero for the original word or k for its kth part
	 * @param leg prefix or fuzzy leg
	 * @param kept number of distinct stems selected by the leg
	 * @param dropped distinct stems offered to any field heap of this leg less the stems selected by the leg
	 * @param limit configured cap on distinct stems for this leg
	 */
	public record CapOutcome(
		int part, @Nonnull FulltextTermExactness leg, int kept, int dropped, int limit
	) implements Serializable {
	}

	/**
	 * Summary of one retention pass, including the pass with lifting for composed searches.
	 *
	 * @param unit work unit of the pass
	 * @param limit inclusive work allowance
	 * @param reserved work reserved for exact terms before pricing any inexact terms
	 * @param stop why the pass stopped admitting inexact stems, or that it finished within the limit
	 * @param firstCut first stem the pass cut, or null if none
	 * @param lifting work performed lifting views in this pass, null in the postings-only unit
	 */
	public record BudgetPass(
		@Nonnull BudgetUnit unit, long limit, long reserved, @Nonnull BudgetStop stop, @Nullable FirstCut firstCut,
		@Nullable LiftingWork lifting
	) implements Serializable {
	}

	/**
	 * Work performed by the lifter during one retention pass, including the work of refused attempts.
	 *
	 * @param attempts field views handed to the lifter
	 * @param reused attempts that reused a memoized lift and performed no reads
	 * @param targetsRead target ids read, including targets whose owners were cached
	 * @param ownerLookups targets whose owners had to be looked up
	 * @param ownerPostings owner ids read while combining partitions, hashing and projecting postings
	 */
	public record LiftingWork(
		int attempts, int reused, long targetsRead, long ownerLookups, long ownerPostings
	) implements Serializable {
	}

	/**
	 * Position and identity of the first stem cut by a retention pass.
	 *
	 * @param word zero-based original word id in the shared split
	 * @param group zero-based execution group id
	 * @param part zero for the original word or k for its kth part
	 * @param term first stem cut in the pass
	 */
	public record FirstCut(int word, int group, int part, @Nonnull String term) implements Serializable {
	}

	/** Work priced by a retention pass. */
	public enum BudgetUnit {
		/** Sum of the posting counts of the field views. */
		POSTINGS,
		/** Target reads and owner fan-out for lifted terms, plus posting counts for own terms. */
		TARGET_AND_OWNER_POSTINGS
	}

	/** How the budget pass finished admitting inexact stems. */
	public enum BudgetStop {
		/** All priced inexact stems fit the remaining allowance. */
		WITHIN_LIMIT,
		/** The first unaffordable inexact stem and subsequent inexact stems were cut. */
		LIMIT_REACHED,
		/** Exact work alone exceeded the allowance, leaving no room for inexact stems. */
		RESERVATION_OVER_LIMIT
	}
}
