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

package io.evitadb.core.query.algebra.fulltext;

import io.evitadb.index.fulltext.FulltextScoreBreakdown;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Candidate-aligned evidence of the executed fulltext score accessors. All nodes share the same sorted, distinct
 * key array. Treat the arrays as read-only. Record equality compares arrays by identity.
 */
public sealed interface FulltextScoreExplanation
	permits FulltextScoreExplanation.SourceScores, FulltextScoreExplanation.FormulaScores,
	FulltextScoreExplanation.CollapsedScores,
	FulltextScoreExplanation.MaskedReferenceScores, FulltextScoreExplanation.MappedReferenceScores,
	FulltextScoreExplanation.CombinedScores {

	/**
	 * Returns the keys explained by this tree.
	 *
	 * @return the shared array of ascending, distinct keys
	 */
	@Nonnull
	int[] keys();

	/**
	 * Returns this node's contribution to its parent.
	 *
	 * @return the composites aligned with the keys, with zero for an unscored key
	 */
	@Nonnull
	long[] composites();

	/**
	 * A source whose evidence is reported at accessor level.
	 *
	 * @param source the executed accessor instance, to be identified by reference
	 * @param keys the shared explained keys
	 * @param composites the aligned source scores
	 */
	record SourceScores(
		@Nonnull FulltextScoreAccessor source, @Nonnull int[] keys, @Nonnull long[] composites
	) implements FulltextScoreExplanation { }

	/**
	 * Production composites and place and word evidence for an executed formula.
	 *
	 * @param source the executed formula, including the expanded terms referenced by the breakdown
	 * @param keys the shared explained keys
	 * @param composites the aligned source scores
	 * @param breakdown the formula's scoring operands and term links
	 * @param places formula places aligned with the breakdown's place ids, with null for an anonymous id
	 */
	record FormulaScores(
		@Nonnull FulltextFormula source, @Nonnull int[] keys, @Nonnull long[] composites,
		@Nonnull FulltextScoreBreakdown breakdown, @Nonnull Place[] places
	) implements FulltextScoreExplanation { }

	/**
	 * The best quality and strength across copies of one source.
	 *
	 * @param keys the shared explained keys
	 * @param composites the aligned scores after collapse
	 * @param copies explanations in copy order, preserving nested collapses
	 * @param qualityCopy first copy with the best quality for each key, or -1 without a score
	 * @param strengthCopy first scoring copy with the best strength for each key, or -1 without a score
	 */
	record CollapsedScores(
		@Nonnull int[] keys, @Nonnull long[] composites, @Nonnull List<FulltextScoreExplanation> copies,
		@Nonnull int[] qualityCopy, @Nonnull int[] strengthCopy
	) implements FulltextScoreExplanation { }

	/**
	 * Direct reference scores admitted by matching rows.
	 *
	 * @param source the executed reference accessor instance
	 * @param keys the shared explained keys
	 * @param composites the aligned scores after masking
	 * @param union the unmasked explanation of the reference union
	 * @param maskedOut true where the union scored a key but no matching row admitted it
	 */
	record MaskedReferenceScores(
		@Nonnull ReferenceFulltextScoreAccessor source, @Nonnull int[] keys, @Nonnull long[] composites,
		@Nonnull FulltextScoreExplanation union, @Nonnull boolean[] maskedOut
	) implements FulltextScoreExplanation { }

	/**
	 * Target scores mapped to the owners of referenced entities or groups. Even for a single owner key, generating
	 * this node scores every matched target and visits the owners of all scored targets.
	 *
	 * @param source the executed owner-mapping accessor instance
	 * @param keys the shared explained owner keys
	 * @param composites the aligned best target quality and halved best target strength
	 * @param strengthBeforeFactor best target strength in fixed-point units before half-up weighting
	 */
	record MappedReferenceScores(
		@Nonnull ReferenceOwnerFulltextScoreAccessor source, @Nonnull int[] keys, @Nonnull long[] composites,
		@Nonnull int[] strengthBeforeFactor
	) implements FulltextScoreExplanation { }

	/**
	 * The quality and strength from the slots in one relevance ordering.
	 *
	 * @param keys the shared explained keys
	 * @param composites the aligned combined scores
	 * @param slots explanations in the ordering's source order
	 * @param qualitySlot first slot with the best quality for each key, or -1 without a score
	 * @param strengthSlot first scoring slot with the best strength for each key, or -1 without a score
	 * @param bestStrength largest strength for each key in fixed-point units
	 * @param strengthSum sum of all slot strengths for each key in fixed-point units
	 * @param requestedBonus rounded bonus before saturation for each key in fixed-point units
	 * @param creditedBonus bonus included in each composite after saturation in fixed-point units
	 */
	record CombinedScores(
		@Nonnull int[] keys, @Nonnull long[] composites, @Nonnull List<FulltextScoreExplanation> slots,
		@Nonnull int[] qualitySlot, @Nonnull int[] strengthSlot, @Nonnull int[] bestStrength,
		@Nonnull long[] strengthSum, @Nonnull long[] requestedBonus, @Nonnull int[] creditedBonus
	) implements FulltextScoreExplanation { }

	/**
	 * Weight of one searched place in an ordering.
	 *
	 * @param place resolved place identity, or null when the formula has none
	 * @param weight effective first expansion weight, or the override for an unretained place.
	 *               Null when the place has no retained expansion and no query override
	 * @param origin whether the ordering overrides the place's schema weight
	 * @param retained whether at least one expansion belongs to the place
	 */
	record PlaceWeight(
		@Nullable Place place, @Nullable Float weight, @Nonnull WeightOrigin origin, boolean retained
	) { }

	/** Origin of the weight applied to a searched place. */
	enum WeightOrigin {
		/** A query override was supplied for the place. */
		QUERY,
		/** The place uses its schema defaults. */
		SCHEMA
	}
}
