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

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextTermHeap.Entry;
import io.evitadb.core.query.filter.translator.fulltext.FulltextTermReach.Kind;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextIndex.SurfaceFormCursor;
import io.evitadb.index.fulltext.typo.FulltextDictionaryWalker;
import io.evitadb.index.fulltext.typo.FulltextTypoParameters;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Expands a word within a profile group. The typed surface words are also looked up in the surface-form lane of each
 * distinct word phase, and every lane hit yields its stem: an exact surface hit counts as an exact term, while lane
 * typo and prefix hits feed the same per-field heaps as the stem legs, so each cap counts both dictionaries
 * together. Exact terms are uncapped. Each other leg keeps at most `TERMS_PER_LEG` hits per field, unions those
 * survivors and selects that many stems by distance, maximum field frequency and term. A global winner survives in
 * a field attaining its maximum frequency: every term ahead of it in that field is also ahead globally. Missing
 * field views are fetched only for global winners.
 *
 * An instance belongs to one query, which reuses its walkers across fields, groups and scopes.
 */
@NotThreadSafe
final class FulltextTermExpansion {
	/**
	 * Per-word, per-profile-group limit of the prefix and typo legs; exact lookups never consume it. The internal
	 * tuning knob `evita.fulltext.termsPerLeg` is read once per JVM at class initialization for measurement and
	 * emergencies. It defaults to 100 and is clamped to [1, 10,000] to bound the per-field heaps and union maps.
	 * Package-private because `TextMatchingExplanationFactory` publishes it as the limit of every cap outcome.
	 */
	static final int TERMS_PER_LEG = resolveTermsPerLeg(Integer.getInteger("evita.fulltext.termsPerLeg"));
	/** Distance ascending, maximum field frequency descending, then term ascending. */
	private static final Comparator<Candidate> LEG_ORDER = (left, right) -> FulltextTermHeap.compare(
		left.distance, left.frequency, left.term, right.distance, right.frequency, right.term
	);
	/** Submitted-search policy fixed for this query. */
	@Nonnull private final FulltextTypoParameters parameters;
	/** Automata built once per variant, maximum edit budget and end mode. */
	@Nonnull private final Map<WalkKey, FulltextDictionaryWalker> walkers = CollectionUtils.createHashMap(8);

	/**
	 * Resolves the internal term limit after the JVM integer-property parser has read it. An unset or unparseable
	 * property supplies null and uses the measured default; configured values cannot allocate unbounded collectors.
	 * @param configured parsed property value, or null when absent or unparseable
	 * @return per-leg term limit in [1, 10,000], default 100
	 */
	static int resolveTermsPerLeg(@Nullable Integer configured) {
		return configured == null ? 100 : Math.clamp(configured, 1, 10_000);
	}

	/**
	 * Creates query-local expansion state.
	 * @param parameters submitted-search policy
	 */
	FulltextTermExpansion(@Nonnull FulltextTypoParameters parameters) {
		this.parameters = parameters;
	}

	/**
	 * Expands a word into its profile's current field generations.
	 * @param index the scope's locale dictionary
	 * @param fieldIds current fields belonging to this profile
	 * @param weightsByFieldId effective weights indexed by current dictionary field id
	 * @param variants the word's analyzed alternatives
	 * @param surfaces query-prepared typed words in the lane normalization space
	 * @param fragments normalized raw fragments prepared around stop removal
	 * @param unfinished whether the actual final raw word remains unclosed
	 * @param evidence fresh evidence filled by this expansion only, which a second expansion refuses; null on every
	 *                 ordinary query
	 * @return field-specific expansions with their best distance and exactness
	 */
	@Nonnull
	List<ExpandedTerm> expand(
		@Nonnull FulltextIndex index, @Nonnull int[] fieldIds, @Nonnull float[] weightsByFieldId,
		@Nonnull String[] variants,
		@Nonnull String[] surfaces, @Nonnull String[] fragments, boolean unfinished,
		@Nullable FulltextExpansionEvidence evidence
	) {
		if (evidence != null) {
			evidence.begin();
		}
		final Map<String, Candidate> exact = CollectionUtils.createLinkedHashMap(variants.length);
		for (int v = 0; v < variants.length; v++) {
			final String variant = variants[v];
			for (final int fieldId : fieldIds) {
				final FieldTerm term = lookUpTerm(index, fieldId, variant);
				if (term != null) {
					offer(exact, fieldId, variant, term.postings(), term.impacts(), 0,
						FulltextTermExactness.EXACT, term.postings().size());
					if (evidence != null) {
						evidence.attachSelected(variant, List.of(new FulltextTermReach(Kind.VARIANT_EXACT, v, 0)));
					}
				}
			}
		}
		final long[] phases = wordPhases(index, fieldIds);
		final SurfaceTermCollector lane = new SurfaceTermCollector(index, fieldIds, exact);
		for (final long phase : phases) {
			for (int input = 0; input < surfaces.length; input++) {
				final String surface = surfaces[input];
				final SurfaceFormCursor cursor = index.requiredSurfaceFormCursor(phase, surface, true);
				while (cursor.next()) {
					if (cursor.belongsToAny(fieldIds)) {
						lane.collectUnlessExact(cursor.stemCharacters(), null, evidence, input);
					}
				}
			}
		}
		if (evidence != null) {
			evidence.finishLeg(FulltextTermExactness.EXACT, exact.size());
		}
		final boolean prefixAllowed = expandsUnfinishedWord(fragments, unfinished);
		final boolean openEnd = prefixAllowed && fragmentLength(fragments) >= this.parameters.openEndedStartLength();
		final Map<String, Candidate> prefix = prefixAllowed
			? collectPrefixes(index, fieldIds, phases, variants, fragments, exact, lane, evidence)
			: CollectionUtils.createHashMap(0);
		final Map<String, Candidate> typo = collectTypos(
			index, fieldIds, phases, variants, surfaces, exact, prefix, openEnd, lane, evidence);
		final List<ExpandedTerm> result = new ArrayList<>(viewCount(exact) + viewCount(prefix) + viewCount(typo));
		append(result, exact, weightsByFieldId);
		append(result, prefix, weightsByFieldId);
		append(result, typo, weightsByFieldId);
		if (evidence != null) {
			evidence.finish();
		}
		return result;
	}

	/**
	 * Collects prefix hits with bounded per-field heaps before selecting global survivors.
	 * @param index locale dictionary
	 * @param fieldIds profile fields
	 * @param phases distinct index word phases of the group
	 * @param variants analyzed alternatives whose prefixes also participate
	 * @param fragments normalized raw fragments
	 * @param exact uncapped exact matches excluded from this leg
	 * @param lane reusable exact field lookup shared by lane hits
	 * @param evidence optional evidence for this expansion
	 * @return at most `TERMS_PER_LEG` stems, including their views in every searched field holding them
	 */
	@Nonnull
	private Map<String, Candidate> collectPrefixes(
		@Nonnull FulltextIndex index, @Nonnull int[] fieldIds, @Nonnull long[] phases,
		@Nonnull String[] variants, @Nonnull String[] fragments, @Nonnull Map<String, Candidate> exact,
		@Nonnull SurfaceTermCollector lane, @Nullable FulltextExpansionEvidence evidence
	) {
		final Set<String> prefixes = CollectionUtils.createHashSet(fragments.length + variants.length);
		for (final String fragment : fragments) {
			if (!fragment.isEmpty()) {
				prefixes.add(fragment);
			}
		}
		for (final String variant : variants) {
			if (!variant.isEmpty()) {
				prefixes.add(variant);
			}
		}
		final Map<String, List<FulltextTermReach>> prefixInputs = evidence == null ? null :
			prefixInputs(variants, fragments);
		final FulltextTermHeap[] fields = newHeaps(fieldIds.length);
		for (int f = 0; f < fieldIds.length; f++) {
			final FulltextTermHeap heap = fields[f];
			for (final String fragment : prefixes) {
				final List<FulltextTermReach> reaches = prefixInputs == null ? null : prefixInputs.get(fragment);
				index.forEachTerm(fieldIds[f], fragment, evidence == null ? (term, postings, impacts) -> {
					if (!exact.containsKey(term)) {
						heap.offer(term, postings, impacts, 0, postings.size());
					}
					return true;
				} : (term, postings, impacts) -> {
					if (!exact.containsKey(term)) {
						evidence.offerStem(term);
						evidence.attachSlot(heap.offer(term, postings, impacts, 0, postings.size()), reaches);
					} else {
						evidence.attachSelected(term, reaches);
					}
					return true;
				});
			}
		}
		for (final long phase : phases) {
			for (int input = 0; input < fragments.length; input++) {
				final String fragment = fragments[input];
				if (!fragment.isEmpty()) {
					final SurfaceFormCursor cursor = index.requiredSurfaceFormCursor(phase, fragment, false);
					while (cursor.next()) {
						if (cursor.belongsToAny(fieldIds)) {
							lane.collectUnlessExact(cursor.stemCharacters(), fields, evidence, input);
						}
					}
				}
			}
		}
		return select(index, fieldIds, fields, FulltextTermExactness.PREFIX, evidence);
	}

	/**
	 * Maps coalesced stem prefix walks to every corresponding original input.
	 * @param variants analyzed alternatives
	 * @param fragments normalized raw fragments
	 * @return the reaches shared by all hits of each nonempty prefix string
	 */
	@Nonnull
	private static Map<String, List<FulltextTermReach>> prefixInputs(
		@Nonnull String[] variants, @Nonnull String[] fragments
	) {
		final Map<String, List<FulltextTermReach>> inputs = CollectionUtils.createHashMap(
			variants.length + fragments.length);
		addPrefixInputs(inputs, variants, Kind.VARIANT_PREFIX);
		addPrefixInputs(inputs, fragments, Kind.FRAGMENT_PREFIX);
		return inputs;
	}

	/**
	 * Adds one input array's prefix reaches, preserving its original indexes.
	 * @param inputs coalesced prefix walks and corresponding reaches
	 * @param words supplied input array
	 * @param kind walk kind identifying that array
	 */
	private static void addPrefixInputs(
		@Nonnull Map<String, List<FulltextTermReach>> inputs, @Nonnull String[] words, @Nonnull Kind kind
	) {
		for (int i = 0; i < words.length; i++) {
			if (!words[i].isEmpty()) {
				inputs.computeIfAbsent(words[i], ignored -> new ArrayList<>()).add(new FulltextTermReach(kind, i, 0));
			}
		}
	}

	/**
	 * Walks each variant and typed surface once with its own maximum edit budget. The heaps merge repeated stems
	 * at their smallest classified distance; exact and selected prefix stems are excluded before any offer.
	 *
	 * With malformed dictionary keys (unpaired surrogates), this walk may recover correctly classified hits that a
	 * narrower walk would skip after a successor seek. Such a hit competes with every other candidate before
	 * selection: it may displace another winner, but the selected leg never exceeds its cap.
	 * @param index locale dictionary
	 * @param fieldIds profile fields
	 * @param phases distinct index word phases of the group
	 * @param variants analyzed alternatives, each with its own edit budget
	 * @param surfaces typed words, each budgeted by its folded length
	 * @param exact uncapped exact matches
	 * @param prefix selected prefix matches; discarded prefixes may compete through a positive-distance path
	 * @param openEnd whether a matching prefix accepts the remaining suffix
	 * @param lane reusable exact field lookup shared by lane hits
	 * @param evidence optional evidence for this expansion
	 * @return at most `TERMS_PER_LEG` fuzzy stems with all their field views
	 */
	@Nonnull
	private Map<String, Candidate> collectTypos(
		@Nonnull FulltextIndex index, @Nonnull int[] fieldIds, @Nonnull long[] phases,
		@Nonnull String[] variants, @Nonnull String[] surfaces, @Nonnull Map<String, Candidate> exact,
		@Nonnull Map<String, Candidate> prefix, boolean openEnd,
		@Nonnull SurfaceTermCollector lane, @Nullable FulltextExpansionEvidence evidence
	) {
		if (!anyAllowsEdits(variants) && !anyAllowsEdits(surfaces)) {
			return CollectionUtils.createHashMap(0);
		}
		final FulltextTermHeap[] fields = newHeaps(fieldIds.length);
		for (int v = 0; v < variants.length; v++) {
			final int input = v;
			final String variant = variants[v];
			final int edits = this.parameters.maxEdits(variant);
			if (edits == 0) {
				continue;
			}
			final FulltextDictionaryWalker walker = walker(variant, edits, openEnd);
			for (int f = 0; f < fieldIds.length; f++) {
				final FulltextTermHeap heap = fields[f];
				index.forEachTerm(fieldIds[f], walker, evidence == null ?
					(term, postings, impacts, distance, frequency) -> {
						if (distance > 0 && !exact.containsKey(term) && !prefix.containsKey(term)) {
							heap.offer(term, postings, impacts, distance, frequency);
						}
						return true;
					} : (term, postings, impacts, distance, frequency) -> {
						if (distance > 0) {
							final List<FulltextTermReach> reach = List.of(
								new FulltextTermReach(Kind.VARIANT_TYPO, input, distance));
							if (!exact.containsKey(term) && !prefix.containsKey(term)) {
								evidence.offerStem(term);
								evidence.attachSlot(heap.offer(term, postings, impacts, distance, frequency), reach);
							} else {
								evidence.attachSelected(term, reach);
							}
						}
						return true;
					});
			}
		}
		for (int v = 0; v < surfaces.length; v++) {
			final int input = v;
			final String surface = surfaces[v];
			final int edits = this.parameters.maxEdits(surface);
			if (edits == 0) {
				continue;
			}
			final boolean surfaceOpenEnd = openEnd && surface.codePointCount(0, surface.length()) >=
				this.parameters.openEndedStartLength();
			final FulltextDictionaryWalker walker = walker(surface, edits, surfaceOpenEnd);
			for (final long phase : phases) {
				walker.walkRequiredSurface(index, phase, evidence == null ? (cursor, distance) -> {
					if (distance > 0 && cursor.belongsToAny(fieldIds)) {
						lane.prepare(cursor.stemCharacters());
						if (!exact.containsKey(lane.probe) && !prefix.containsKey(lane.probe)) {
							lane.collect(distance, fields, null, 0);
						}
					}
					return true;
				} : (cursor, distance) -> {
					if (distance > 0 && cursor.belongsToAny(fieldIds)) {
						lane.prepare(cursor.stemCharacters());
						final Candidate exactHit = exact.get(lane.probe);
						final Candidate excluded = exactHit == null ? prefix.get(lane.probe) : exactHit;
						if (excluded == null) {
							lane.collect(distance, fields, evidence, input);
						} else {
							evidence.attachSelected(excluded.term,
								List.of(new FulltextTermReach(Kind.SURFACE_TYPO, input, distance)));
						}
					}
					return true;
				});
			}
		}
		return select(index, fieldIds, fields, FulltextTermExactness.FUZZY, evidence);
	}

	/**
	 * Tells whether the submitted policy grants an edit to at least one of the words.
	 * @param words analyzed variants or typed surface words of one query word
	 * @return true when any word is long enough for a typo walk
	 */
	private boolean anyAllowsEdits(@Nonnull String[] words) {
		for (final String word : words) {
			if (this.parameters.maxEdits(word) > 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Collects phase identities without boxing, once per group expansion rather than once per field walk.
	 * @param index locale index owning the field metadata
	 * @param fieldIds current fields of this profile
	 * @return distinct index word-phase fingerprints in field order
	 */
	@Nonnull
	private static long[] wordPhases(@Nonnull FulltextIndex index, @Nonnull int[] fieldIds) {
		final long[] phases = new long[fieldIds.length];
		int count = 0;
		for (final int fieldId : fieldIds) {
			final long phase = index.getWordPhaseId(fieldId);
			boolean found = false;
			for (int i = 0; i < count; i++) {
				found |= phases[i] == phase;
			}
			if (!found) {
				phases[count++] = phase;
			}
		}
		return Arrays.copyOf(phases, count);
	}

	/**
	 * Retrieves or builds the variant's automaton once for this query.
	 * @param variant analyzed alternative
	 * @param edits maximum edit budget of this word
	 * @param openEnd acceptance of arbitrary suffixes
	 * @return reusable, non-reentrant walker
	 */
	@Nonnull
	private FulltextDictionaryWalker walker(@Nonnull String variant, int edits, boolean openEnd) {
		final WalkKey key = new WalkKey(variant, edits, openEnd);
		final FulltextDictionaryWalker existing = this.walkers.get(key);
		if (existing != null) {
			return existing;
		}
		final FulltextDictionaryWalker walker = new FulltextDictionaryWalker(variant, edits,
			this.parameters.nonFuzzyPrefix(), this.parameters.transpositions(), openEnd);
		this.walkers.put(key, walker);
		return walker;
	}

	/**
	 * Starts one leg's bounded field collectors.
	 * @param count number of searched fields
	 * @return one empty heap per field
	 */
	@Nonnull
	private static FulltextTermHeap[] newHeaps(int count) {
		final FulltextTermHeap[] fields = new FulltextTermHeap[count];
		for (int i = 0; i < count; i++) {
			fields[i] = new FulltextTermHeap(TERMS_PER_LEG);
		}
		return fields;
	}

	/**
	 * Unions at most fields-times-cap hits, selects the global top terms and reacquires only missing winner views.
	 * @param index locale dictionary
	 * @param fieldIds searched field generations
	 * @param fields bounded field survivors
	 * @param exactness this leg's matching class
	 * @param evidence optional evidence for this expansion
	 * @return selected terms in deterministic leg order, with every available field view
	 */
	@Nonnull
	private static Map<String, Candidate> select(
		@Nonnull FulltextIndex index, @Nonnull int[] fieldIds, @Nonnull FulltextTermHeap[] fields,
		@Nonnull FulltextTermExactness exactness, @Nullable FulltextExpansionEvidence evidence
	) {
		final Map<String, Candidate> union = CollectionUtils.createHashMap(fieldIds.length * TERMS_PER_LEG);
		for (int f = 0; f < fields.length; f++) {
			final FulltextTermHeap heap = fields[f];
			for (int i = 0; i < heap.size(); i++) {
				final FulltextTermHeap.Entry hit = heap.get(i);
				offer(union, fieldIds[f], hit.term(), hit.postings(), hit.impacts(), hit.distance(), exactness,
					hit.frequency());
			}
		}
		final Candidate[] ordered = union.values().toArray(Candidate[]::new);
		Arrays.sort(ordered, LEG_ORDER);
		final int count = Math.min(TERMS_PER_LEG, ordered.length);
		final Map<String, Candidate> selected = CollectionUtils.createLinkedHashMap(count);
		for (int i = 0; i < count; i++) {
			final Candidate candidate = ordered[i];
			for (final int fieldId : fieldIds) {
				if (!candidate.hasField(fieldId)) {
					final FieldTerm found = lookUpTerm(index, fieldId, candidate.term);
					if (found != null) {
						offer(union, fieldId, candidate.term, found.postings(), found.impacts(), candidate.distance,
							candidate.exactness, found.postings().size());
					}
				}
			}
			selected.put(candidate.term, candidate);
		}
		if (evidence != null) {
			// Only global winners carry reaches, including into views reacquired from other fields.
			for (final FulltextTermHeap heap : fields) {
				for (int i = 0; i < heap.size(); i++) {
					final Entry entry = heap.get(i);
					if (selected.containsKey(entry.term())) {
						evidence.select(entry);
					}
				}
			}
			evidence.finishLeg(exactness, count);
		}
		return selected;
	}

	/**
	 * Tests the submitted input-mode guards before expanding the final word.
	 * @param fragments normalized raw fragments
	 * @param unfinished whether the actual final word is unclosed
	 * @return whether unfinished-word expansion is enabled at this length
	 */
	boolean expandsUnfinishedWord(@Nonnull String[] fragments, boolean unfinished) {
		return unfinished && this.parameters.prefixLeg() &&
			fragmentLength(fragments) >= this.parameters.minFragmentLength();
	}

	/**
	 * Counts normalized fragment code points before stemming.
	 * @param fragments raw fragments emitted by normalization
	 * @return greatest fragment length, or zero
	 */
	private static int fragmentLength(@Nonnull String[] fragments) {
		int length = 0;
		for (final String fragment : fragments) {
			length = Math.max(length, fragment.codePointCount(0, fragment.length()));
		}
		return length;
	}

	/**
	 * Reads exact field views without copying postings or impacts.
	 * @param index locale dictionary
	 * @param fieldId current field generation
	 * @param term exact analyzed term
	 * @return borrowed dictionary views, or null when the term is absent or has no postings
	 */
	@Nullable
	static FieldTerm lookUpTerm(@Nonnull FulltextIndex index, int fieldId, @Nonnull String term) {
		final FieldTerm[] found = new FieldTerm[1];
		index.forEachTerm(fieldId, term, (visited, postings, impacts) -> {
			if (visited.equals(term) && !postings.isEmpty()) {
				found[0] = new FieldTerm(fieldId, postings, impacts);
			}
			return false;
		});
		return found[0];
	}

	/**
	 * Merges a retained field view into a bounded union or the uncapped exact leg.
	 * @param candidates terms already collected
	 * @param fieldId hit field
	 * @param term bare stem
	 * @param postings borrowed posting view
	 * @param impacts impacts aligned with postings
	 * @param distance hit distance
	 * @param exactness matching class of the collecting leg
	 * @param frequency document frequency in this field
	 * @throws GenericEvitaInternalError when the term was already collected under another matching class
	 */
	private static void offer(
		@Nonnull Map<String, Candidate> candidates, int fieldId, @Nonnull String term,
		@Nonnull Bitmap postings, @Nonnull ImpactView impacts, int distance,
		@Nonnull FulltextTermExactness exactness, int frequency
	) {
		final Candidate candidate;
		final Candidate existing = candidates.get(term);
		if (existing == null) {
			candidate = new Candidate(term, distance, exactness);
			candidates.put(term, candidate);
		} else {
			candidate = existing;
		}
		if (exactness != candidate.exactness) {
			throw new GenericEvitaInternalError("Fulltext term `" + term + "` was offered as " +
				candidate.exactness + " and " + exactness + " in one leg.");
		}
		candidate.distance = Math.min(candidate.distance, distance);
		candidate.frequency = Math.max(candidate.frequency, frequency);
		if (!candidate.hasField(fieldId)) {
			candidate.fields.add(new FieldTerm(fieldId, postings, impacts));
		}
	}

	/**
	 * Counts selected field views before allocating the result array list.
	 * @param candidates selected terms
	 * @return exact number of result entries
	 */
	private static int viewCount(@Nonnull Map<String, Candidate> candidates) {
		int count = 0;
		for (final Candidate candidate : candidates.values()) {
			count += candidate.fields.size();
		}
		return count;
	}

	/**
	 * Emits selected borrowed field views with the term's merged match metadata.
	 * @param result destination in leg order
	 * @param candidates selected stems
	 * @param weightsByFieldId effective weights indexed by dictionary field id
	 */
	private static void append(
		@Nonnull List<ExpandedTerm> result, @Nonnull Map<String, Candidate> candidates,
		@Nonnull float[] weightsByFieldId
	) {
		for (final Candidate candidate : candidates.values()) {
			for (final FieldTerm field : candidate.fields) {
				result.add(new ExpandedTerm(field.fieldId(), candidate.term, field.postings(), field.impacts(),
					candidate.distance, candidate.exactness, field.fieldId(), weightsByFieldId[field.fieldId()]));
			}
		}
	}

	/** Reuses exact field probes and a map search key across every lane hit, freezing only retained terms. */
	private static final class SurfaceTermCollector {
		/** Fields of this profile group. */
		@Nonnull private final int[] fieldIds;
		/** One reusable dictionary lookup per searched field. */
		@Nonnull private final FulltextIndex.TermLookup[] lookups;
		/** Uncapped exact entries. */
		@Nonnull private final Map<String, Candidate> exact;
		/** Query-only borrowed-character search object, never inserted into a map or set. */
		@Nonnull private final BorrowedTerm probe = new BorrowedTerm();

		/**
		 * Prepares all field framing once for this expansion.
		 * @param index locale dictionary
		 * @param fieldIds current searched field generations
		 * @param exact uncapped exact matches
		 */
		private SurfaceTermCollector(
			@Nonnull FulltextIndex index, @Nonnull int[] fieldIds, @Nonnull Map<String, Candidate> exact
		) {
			this.fieldIds = fieldIds;
			this.exact = exact;
			this.lookups = new FulltextIndex.TermLookup[fieldIds.length];
			for (int i = 0; i < fieldIds.length; i++) {
				this.lookups[i] = index.termLookup(fieldIds[i]);
			}
		}

		/**
		 * Rebinds the query-only exclusion probe to the current cursor's decoded stem.
		 * @param stem borrowed cursor characters, unchanged until collection finishes
		 */
		private void prepare(@Nonnull CharSequence stem) {
			this.probe.characters = stem;
			int hash = 0;
			for (int i = 0; i < stem.length(); i++) {
				hash = 31 * hash + stem.charAt(i);
			}
			this.probe.hash = hash;
		}

		/**
		 * Collects a distance-zero lane hit unless the exact entries already hold its stem, including a stem the
		 * exact lane leg itself collected through an earlier surface or phase.
		 * @param stem borrowed cursor characters, unchanged until collection finishes
		 * @param heaps common prefix collectors, or null for the uncapped exact leg
		 * @param evidence optional evidence for this expansion
		 * @param input position in the fragment array in the prefix leg, in the surface array in the exact leg
		 */
		private void collectUnlessExact(
			@Nonnull CharSequence stem, @Nullable FulltextTermHeap[] heaps,
			@Nullable FulltextExpansionEvidence evidence, int input
		) {
			prepare(stem);
			if (!this.exact.containsKey(this.probe)) {
				collect(0, heaps, evidence, input);
			} else if (evidence != null) {
				evidence.attachSelected(this.exact.get(this.probe).term, surfaceReach(0, heaps, input));
			}
		}

		/**
		 * Finds field frequencies, tests competitiveness, then freezes and acquires views for retained hits only.
		 * With evidence, a hit the heap declines still leaves its reach on the slot when that heap already holds
		 * the stem.
		 * @param distance accepted folded distance
		 * @param heaps common prefix/typo collectors, or null for the uncapped exact leg
		 * @param evidence optional evidence for this expansion
		 * @param input position in the fragment array in the prefix leg, in the surface array otherwise
		 */
		private void collect(
			int distance, @Nullable FulltextTermHeap[] heaps, @Nullable FulltextExpansionEvidence evidence, int input
		) {
			String retained = null;
			for (int i = 0; i < this.lookups.length; i++) {
				final FulltextIndex.TermLookup lookup = this.lookups[i];
				if (!lookup.find(this.probe.characters)) {
					continue;
				}
				final int frequency = lookup.size();
				if (heaps == null || heaps[i].canOffer(this.probe.characters, this.probe.hash, distance, frequency)) {
					if (retained == null) {
						retained = this.probe.characters.toString();
					}
					final Entry entry;
					if (heaps == null) {
						offer(this.exact, this.fieldIds[i], retained, lookup.postings(), lookup.impacts(), 0,
							FulltextTermExactness.EXACT, frequency);
						entry = null;
					} else {
						entry = heaps[i].offer(retained, lookup.postings(), lookup.impacts(), distance, frequency);
					}
					if (evidence != null) {
						final List<FulltextTermReach> reach = surfaceReach(distance, heaps, input);
						if (heaps == null) {
							evidence.attachSelected(retained, reach);
						} else {
							evidence.offerStem(retained);
							evidence.attachSlot(entry, reach);
						}
					}
				} else if (evidence != null) {
					evidence.offerStem(this.probe.characters);
					final Entry entry = heaps[i].find(this.probe.characters, this.probe.hash);
					if (entry != null) {
						evidence.attachSlot(entry, surfaceReach(distance, heaps, input));
					}
				}
			}
		}

		/**
		 * Labels a recorded lane hit by the leg that evaluated it.
		 * @param distance lane hit distance
		 * @param heaps bounded prefix/typo collectors, or null for exact
		 * @param input position in the fragment array in the prefix leg, in the surface array otherwise
		 * @return the lane reach to attach
		 */
		@Nonnull
		private static List<FulltextTermReach> surfaceReach(
			int distance, @Nullable FulltextTermHeap[] heaps, int input
		) {
			final Kind kind;
			if (distance > 0) {
				kind = Kind.SURFACE_TYPO;
			} else if (heaps == null) {
				kind = Kind.SURFACE_EXACT;
			} else {
				kind = Kind.FRAGMENT_SURFACE_PREFIX;
			}
			return List.of(new FulltextTermReach(kind, input, distance));
		}
	}

	/**
	 * HashMap/HashSet query probe over borrowed characters. Its hash and comparison match stored String keys. This
	 * deliberately asymmetric search object is never stored: hash collections compare the query to the stored key,
	 * so the stored immutable String's equality and hash semantics remain unchanged.
	 */
	private static final class BorrowedTerm {
		/** Cursor-owned characters of the current hit. */
		@Nonnull private CharSequence characters = "";
		/** String-compatible hash recomputed when the probe is rebound. */
		private int hash;

		/** Creates the one mutable map search probe owned by a lane collector. */
		private BorrowedTerm() { }

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public boolean equals(@Nullable Object other) {
			return this == other || other instanceof String term && CharSequence.compare(this.characters, term) == 0;
		}
	}

	/**
	 * Query-local automaton identity; prefix and transposition policy are fixed on the enclosing instance.
	 * @param term analyzed alternative
	 * @param edits maximum accepted distance
	 * @param openEnd whether a matching prefix accepts its remaining suffix
	 */
	private record WalkKey(@Nonnull String term, int edits, boolean openEnd) { }

	/**
	 * Borrowed views in one selected field.
	 * @param fieldId current field generation
	 * @param postings primary keys containing the term
	 * @param impacts aligned impact bytes
	 */
	record FieldTerm(int fieldId, @Nonnull Bitmap postings, @Nonnull ImpactView impacts) { }

	/** A union candidate, bounded by the total number of retained field hits. */
	private static final class Candidate {
		/** Bare dictionary stem. */
		@Nonnull private final String term;
		/** Borrowed field views; total views across a union are bounded by field-count times cap. */
		@Nonnull private final List<FieldTerm> fields = new ArrayList<>(2);
		/** Smallest distance across variants. */
		private int distance;
		/** Matching class of the leg that collected it. */
		@Nonnull private final FulltextTermExactness exactness;
		/** Maximum document frequency over fields. */
		private int frequency;

		/**
		 * Starts a union candidate.
		 * @param term bare dictionary stem
		 * @param distance first hit distance
		 * @param exactness first matching class
		 */
		private Candidate(@Nonnull String term, int distance, @Nonnull FulltextTermExactness exactness) {
			this.term = term;
			this.distance = distance;
			this.exactness = exactness;
		}

		/**
		 * Checks whether a retained view already covers a field.
		 * @param fieldId searched field generation
		 * @return true when this candidate holds that field's dictionary view
		 */
		private boolean hasField(int fieldId) {
			for (final FieldTerm field : this.fields) {
				if (field.fieldId() == fieldId) {
					return true;
				}
			}
			return false;
		}
	}
}
