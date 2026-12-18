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

import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.*;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.NO_CANDIDATES;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.NONE_MATCHED;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.NO_TEXT_SOURCE;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.RANKED;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.StepKind.TEXT;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin.SCHEMA;
import static io.evitadb.api.requestResponse.schema.FulltextFieldKind.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Named.named;

/** Pins the public ranking record's text form with hand-built evidence. */
@DisplayName("Ranking explanation")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(FULLTEXT)
class RankingExplanationTest {

	/** Builds one text row whose source retains only totals. */
	@Nonnull
	private static RankingEntity rankingTextRow(
		int key, int matched, int typos, int inexact, @Nonnull String points
	) {
		final BigDecimal strength = new BigDecimal(points);
		final TextQuality quality = new TextQuality(matched, null, typos, inexact, List.of(0), List.of());
		final SourceStrength source = new SourceStrength(
			List.of(0), strength, true, strength.add(strength), false, List.of()
		);
		final TextStrength scores = new TextStrength(strength, strength, BigDecimal.ZERO, List.of(source));
		return new RankingEntity(key, key, null, 0, null, new TextRank(key, quality, scores));
	}

	/** Places a text row in a segment at a rank of an ordering, keeping its evidence and global position. */
	@Nonnull
	private static RankingEntity placedIn(@Nonnull RankingEntity row, int segment, int ordering, int rank) {
		final TextRank text = Objects.requireNonNull(row.text());
		return new RankingEntity(row.primaryKey(), row.position(), segment, ordering, null,
			new TextRank(rank, text.quality(), text.strength()));
	}

	/** Builds segment 3 with the supplied outcome. */
	@Nonnull
	private static RankingSegment segmentOutcome(
		@Nullable Integer limit, boolean reached, @Nullable Integer first, @Nullable Integer taken,
		@Nullable Boolean complete
	) {
		return new RankingSegment(3, null, "orderBy(relevanceText())", limit, reached, first, taken, complete,
			List.of());
	}

	/** Supplies segment outcomes that contradict their reach state, limit or position range. */
	@Nonnull
	static Stream<Named<RankingSegment>> contradictorySegments() {
		return Stream.of(
			named("not reached but took an entity", segmentOutcome(null, false, null, 1, null)),
			named("not reached with a first position", segmentOutcome(null, false, 1, null, null)),
			named("not reached with a completion", segmentOutcome(null, false, null, null, true)),
			named("reached without a count", segmentOutcome(null, true, null, null, null)),
			named("reached with a count and no completion", segmentOutcome(null, true, 1, 1, null)),
			named("took nothing from a first position", segmentOutcome(null, true, 1, 0, true)),
			named("took an entity without a first position", segmentOutcome(null, true, null, 1, true)),
			named("took an entity from position zero", segmentOutcome(null, true, 0, 1, true)),
			named("took a negative count", segmentOutcome(null, true, null, -1, true)),
			named("took more than its limit", segmentOutcome(1, true, 1, 2, true)),
			named("filled its limit but stayed partial", segmentOutcome(1, true, 1, 1, false)),
			named("ends past the last position", segmentOutcome(null, true, Integer.MAX_VALUE, 2, true))
		);
	}

	/** Supplies a value of each reportable non-string attribute type with its printed form. */
	@Nonnull
	static Stream<Arguments> reportableAttributeValues() {
		return Stream.of(
			Arguments.of(42, "42"),
			Arguments.of(true, "true"),
			Arguments.of('x', "'x'"),
			Arguments.of(LocalDate.of(2026, 12, 5), "2026-12-05")
		);
	}

	/** Exercises the complete text output. */
	@Nested
	@DisplayName("Text form")
	class RankedRecordText {

		/** A wholly empty record has a short text form. */
		@Test
		@DisplayName("Prints a wholly empty ranking")
		void shouldPrintNothingRankedWhenRecordIsEmpty() {
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(), List.of());
			assertEquals("""
				nothing ranked
				""".stripTrailing(), ranking.toString());
		}

		/** Without a text source the order has a path and an outcome but no weights. */
		@Test
		@DisplayName("Prints a source-free ordering without page rows")
		void shouldPrintNoPageWhenOnlySourceFreeOrderingIsRecorded() {
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", NO_TEXT_SOURCE,
				null, List.of(), List.of(new RankingStep(TEXT, null, null, null)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order), List.of());
			assertEquals("""
				ranking · no entity on the page · 1 ordering
				relevanceText · ordering 0 · NO_TEXT_SOURCE · sources []
				  path: orderBy › relevanceText
				""".stripTrailing(), ranking.toString());
		}

		/** Each pair differs first in one lane, with a final primary-key tie across different decimal scales. */
		@Test
		@DisplayName("Explains the deciding lane for every pair of adjacent ranks")
		void shouldPrintEveryRankingTieBreakWhenRowsShareAnOrdering() {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.30"), new BigDecimal("0.50"), List.of());
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED,
				null, List.of(0), List.of(new RankingStep(TEXT, 6, 6, policy)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order), List.of(
				rankingTextRow(1, 3, 0, 0, "10.000"),
				rankingTextRow(2, 2, 0, 0, "10.00"),
				rankingTextRow(3, 2, 1, 1, "10.00"),
				rankingTextRow(4, 2, 1, 2, "12.50"),
				rankingTextRow(5, 2, 1, 2, "10.00"),
				rankingTextRow(6, 2, 1, 2, "10.000")
			));
			assertEquals("""
				ranking · 6 entities on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0]
				  path: orderBy › relevanceText
				  TEXT · 6 in · 6 out
				  weights: none on this page
				  strength rule: best + 0.30 × the rest · reference target × 0.50 · engine rounds to 1/8 point and caps
				entities
				  1. #1 · ordering 0 rank 1 · words 3/?, exact · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				    decided by quality: words 3/? vs 2/?
				  2. #2 · ordering 0 rank 2 · words 2/?, exact · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				    decided by quality: typos 0 vs 1
				  3. #3 · ordering 0 rank 3 · words 2/?, typos 1, inexact 1 · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				    decided by quality: inexact words 1 vs 2
				  4. #4 · ordering 0 rank 4 · words 2/?, typos 1, inexact 2 · quality sources [0]
				    strength 12.5 · best source 12.5 · other sources 0
				    source [0] 12.5 (best) · before reference factor 25 · no place detail
				    same quality, decided by strength: 12.5 vs 10
				  5. #5 · ordering 0 rank 5 · words 2/?, typos 1, inexact 2 · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				    same quality and strength, decided by primary key: #5 before #6
				  6. #6 · ordering 0 rank 6 · words 2/?, typos 1, inexact 2 · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				""".stripTrailing(), ranking.toString());
		}

		/** Segment outcomes, qualified places and source-level strengths share the same page. */
		@Test
		@DisplayName("Prints segments, place evidence and source totals on a mixed page")
		void shouldPrintSegmentAndSourceEvidenceWhenRankingIsMixed() {
			final String notesOverride =
				"orderBy(relevanceText(referenceWeight('category',entityWeight(associatedDataWeight('notes',0.05)))))";
			final List<RankingSegment> segments = List.of(
				new RankingSegment(0, null, notesOverride, 1, true, 1, 1, true, List.of(0)),
				new RankingSegment(1, "entityHaving(attributeEquals('code','Z'))",
					"orderBy(relevanceText())", null, true, null, 0, true, List.of(1)),
				new RankingSegment(2, null, "orderBy(attributeNatural('code',DESC),entityPrimaryKeyNatural(ASC))",
					null, true, 2, 3, false, List.of()),
				new RankingSegment(3, "entityHaving(entityPrimaryKeyInSet(99))",
					"orderBy(entityPrimaryKeyNatural())", 1, false, null, null, null, List.of())
			);
			final BigDecimal cap = new BigDecimal("8191.875");
			final BigDecimal share = new BigDecimal("0.3");
			final BigDecimal targetFactor = new BigDecimal("0.50");
			final PolicyPlace text =
				new PolicyPlace(0, 0, null, ATTRIBUTE, null, "text", new BigDecimal("40.0"), SCHEMA);
			final PolicyPlace labels = new PolicyPlace(1, 0, null, REFERENCE_ATTRIBUTE, "labels", "name", null, SCHEMA);
			final PolicyPlace summary = new PolicyPlace(0, 2, null, ATTRIBUTE, null, "summary", null, SCHEMA);
			final PolicyPlace categoryName =
				new PolicyPlace(0, null, "category", ATTRIBUTE, null, "name", new BigDecimal("0.125"), SCHEMA);
			// Only segment 0 overrides the composed notes weight; segment 1 sees the schema weight.
			final TextPolicy overridden = new TextPolicy(share, targetFactor, List.of(text,
				new PolicyPlace(0, 1, "category", ASSOCIATED_DATA, null, "notes", new BigDecimal("0.05"),
					WeightOrigin.QUERY),
				labels, summary, categoryName));
			final TextPolicy inherited = new TextPolicy(share, targetFactor, List.of(text,
				new PolicyPlace(0, 1, "category", ASSOCIATED_DATA, null, "notes", new BigDecimal("0.5"), SCHEMA),
				labels, summary, categoryName));
			final List<RankingOrdering> orderings = List.of(
				new RankingOrdering(0, "orderBy › segments › segment[0] › orderBy › relevanceText", RANKED, 0,
					List.of(0, 1, 2, 3), List.of(new RankingStep(TEXT, 4, 1, overridden))),
				new RankingOrdering(1, "orderBy › segments › segment[1] › orderBy › relevanceText", NO_CANDIDATES, 1,
					List.of(0, 1, 2, 3), List.of(new RankingStep(TEXT, null, null, inherited)))
			);
			final SourceStrength own = new SourceStrength(List.of(0, 1), cap, true, null, false,
				List.of(
					new PlaceStrength(0, 254, new BigDecimal("40.0"), cap, true,
						List.of(new PlaceTerm(0, "quartz", 127, true), new PlaceTerm(0, "quart", 81, false),
							new PlaceTerm(1, "amber", 127, true))),
					new PlaceStrength(1, 40, new BigDecimal("0.05"), new BigDecimal("2"), false,
						List.of(new PlaceTerm(1, "amber", 40, true))),
					new PlaceStrength(null, 1, new BigDecimal("0.125"), new BigDecimal("0.125"), false,
						List.of(new PlaceTerm(3, "copper", 1, true)))
				));
			final SourceStrength mapped = new SourceStrength(List.of(2), new BigDecimal("12.5"), false,
				new BigDecimal("25.0"), false, List.of());
			final SourceStrength masked = new SourceStrength(List.of(3), BigDecimal.ZERO, false, null, true, List.of());
			final TextStrength strength = new TextStrength(cap, cap, mapped.strength(),
				List.of(own, mapped, masked));
			final TextQuality quality = new TextQuality(3, 4, 2, 2, List.of(0), List.of(
				new WordMatch(0, "quartz", EXACT, 0), new WordMatch(1, "ambr", FUZZY, 2),
				new WordMatch(2, "iron", null, null), new WordMatch(3, "copp", PREFIX, 0)
			));
			final RankingExplanation ranking = new RankingExplanation(segments, orderings, List.of(
				new RankingEntity(5, 1, 0, 0, null, new TextRank(1, quality, strength)),
				new RankingEntity(7, 2, 2, null, new AttributePosition("code", 1, "E's"), null),
				new RankingEntity(8, 3, 2, null, new AttributePosition("code", 2, null), null),
				new RankingEntity(9, 4, 2, null, null, null)
			));
			assertEquals("""
				ranking · 4 entities on the page · 4 segments · 2 orderings
				segment 0 · orderBy(relevanceText(referenceWeight('category',entityWeight(\
				associatedDataWeight('notes',0.05))))) · limit 1 · positions 1-1 · took 1, complete · orderings [0]
				segment 1 · orderBy(relevanceText()) · filter entityHaving(attributeEquals('code','Z'))\s\
				· took nothing, complete · orderings [1]
				segment 2 · orderBy(attributeNatural('code',DESC),entityPrimaryKeyNatural(ASC)) · from position 2\s\
				· took 3, partial · orderings []
				segment 3 · orderBy(entityPrimaryKeyNatural()) · filter entityHaving(entityPrimaryKeyInSet(99))\s\
				· limit 1 · NOT_REACHED · orderings []
				relevanceText · ordering 0 · RANKED · segment 0 · sources [0, 1, 2, 3]
				  path: orderBy › segments › segment[0] › orderBy › relevanceText
				  TEXT · 4 in · 1 out
				  weights: text ×40.0 (schema) [source 0, place 0], category › notes (associated data) ×0.05 (query)\s\
				[source 0, place 1]
				    + 2 places without a match on this page: labels.name ×? (schema) [source 1, place 0],\s\
				summary ×? (schema) [source 0, place 2]
				    + 1 place with unknown match on this page: category › name ×0.125 (schema) [source 0, place ?]
				  strength rule: best + 0.3 × the rest · reference target × 0.50 · engine rounds to 1/8 point and caps
				relevanceText · ordering 1 · NO_CANDIDATES · segment 1 · sources [0, 1, 2, 3]
				  path: orderBy › segments › segment[1] › orderBy › relevanceText
				  TEXT
				  weights: none on this page
				    + 5 places without a match on this page: text ×40.0 (schema) [source 0, place 0],\s\
				category › notes (associated data) ×0.5 (schema) [source 0, place 1], labels.name ×? (schema)\s\
				[source 1, place 0], summary ×? (schema) [source 0, place 2], category › name ×0.125 (schema)\s\
				[source 0, place ?]
				  strength rule: best + 0.3 × the rest · reference target × 0.50 · engine rounds to 1/8 point and caps
				entities
				  1. #5 · segment 0 · ordering 0 rank 1 · words 3/4, typos 2, inexact 2 · quality sources [0]
				    strength 8191.875 · best source 8191.875 · other sources 12.5
				    source [0, 1] 8191.875 (best)
				      text [place 0] · raw 254 · ×40.0 · 8191.875 · saturated · terms: word 1 quartz 127*,\s\
				word 1 quart 81, word 2 amber 127*
				      category › notes (associated data) [place 1] · raw 40 · ×0.05 · 2 · terms: word 2 amber 40*
				      place ? · raw 1 · ×0.125 · 0.125 · terms: word 4 copper 1*
				    source [2] 12.5 · before reference factor 25 · no place detail
				    source [3] 0 · masked out · no place detail
				    words: word 1 "quartz" EXACT, word 2 "ambr" FUZZY d=2, word 3 "iron" missing, word 4 "copp" PREFIX
				  2. #7 · segment 2 · code 1 (value 'E\\'s')
				  3. #8 · segment 2 · code 2 (no value)
				  4. #9 · segment 2
				""".stripTrailing(), ranking.toString());
		}

		/** A mapped score and a masked slot report their totals with no place or quality word details. */
		@Test
		@DisplayName("Prints two source totals when their place evidence is absent")
		void shouldPrintTwoSourceTotalsWhenReferenceLacksPlaceEvidence() {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of());
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0, 1), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final BigDecimal score = new BigDecimal("2.625");
			final TextStrength strength = new TextStrength(score, score, BigDecimal.ZERO, List.of(
				new SourceStrength(List.of(0), score, true, new BigDecimal("5.125"), false, List.of()),
				new SourceStrength(List.of(1), BigDecimal.ZERO, false, null, true, List.of())
			));
			final TextQuality quality = new TextQuality(1, null, 0, 0, List.of(0), List.of());
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, new TextRank(1, quality, strength))));
			assertEquals("""
				ranking · 1 entity on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0, 1]
				  path: orderBy › relevanceText
				  TEXT · 1 in · 1 out
				  weights: none on this page
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #7 · ordering 0 rank 1 · words 1/?, exact · quality sources [0]
				    strength 2.625 · best source 2.625 · other sources 0
				    source [0] 2.625 (best) · before reference factor 5.125 · no place detail
				    source [1] 0 · masked out · no place detail
				""".stripTrailing(), ranking.toString());
		}

		/** The engine rounds the 0.6375-point bonus to five eighths before crediting the slot and the row. */
		@Test
		@DisplayName("Prints the recorded strength when the place fold rounds to eighths")
		void shouldPrintRecordedPointsWhenPlaceFoldRounds() {
			final BigDecimal weight = new BigDecimal("0.125");
			final BigDecimal points = new BigDecimal("10.625");
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of(
				new PolicyPlace(0, 0, null, ATTRIBUTE, null, "text", weight, SCHEMA),
				new PolicyPlace(0, null, null, ATTRIBUTE, null, "title", weight, SCHEMA)
			));
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final SourceStrength source = new SourceStrength(List.of(0), points, true, null, false, List.of(
				new PlaceStrength(0, 80, weight, BigDecimal.TEN, false, List.of(new PlaceTerm(0, "quartz", 80, true))),
				new PlaceStrength(null, 17, weight, new BigDecimal("2.125"), false,
					List.of(new PlaceTerm(0, "quartz", 17, true)))
			));
			final TextRank text = new TextRank(1,
				new TextQuality(1, 1, 0, 0, List.of(0), List.of(new WordMatch(0, "quartz", EXACT, 0))),
				new TextStrength(points, points, BigDecimal.ZERO, List.of(source)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, text)));
			assertEquals("""
				ranking · 1 entity on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0]
				  path: orderBy › relevanceText
				  TEXT · 1 in · 1 out
				  weights: text ×0.125 (schema) [source 0, place 0]
				    + 1 place with unknown match on this page: title ×0.125 (schema) [source 0, place ?]
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #7 · ordering 0 rank 1 · words 1/1, exact · quality sources [0]
				    strength 10.625 · best source 10.625 · other sources 0
				    source [0] 10.625 (best)
				      text [place 0] · raw 80 · ×0.125 · 10 · terms: word 1 quartz 80*
				      place ? · raw 17 · ×0.125 · 2.125 · terms: word 1 quartz 17*
				    words: word 1 "quartz" EXACT
				""".stripTrailing(), ranking.toString());
		}

		/**
		 * A hit carries its place's exact address: a place with an id is matched only by a hit at that id, and a place
		 * without one has an unknown match when its source was hit without an id, and no match otherwise.
		 */
		@Test
		@DisplayName("Classifies policy places by the exact address of the page hits")
		void shouldClassifyPolicyPlacesByExactHitAddressWhenHitsLackPlaceIds() {
			final BigDecimal weight = new BigDecimal("1.0");
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of(
				new PolicyPlace(0, 0, null, ATTRIBUTE, null, "text", weight, SCHEMA),
				new PolicyPlace(0, 1, null, ATTRIBUTE, null, "summary", weight, SCHEMA),
				new PolicyPlace(0, null, null, ATTRIBUTE, null, "title", weight, SCHEMA),
				new PolicyPlace(1, null, null, ATTRIBUTE, null, "name", weight, SCHEMA),
				new PolicyPlace(2, null, null, ATTRIBUTE, null, "lead", weight, SCHEMA)
			));
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0, 1, 2), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final SourceStrength own = new SourceStrength(List.of(0), new BigDecimal("10.25"), true, null, false,
				List.of(
					new PlaceStrength(0, 10, weight, BigDecimal.TEN, false,
						List.of(new PlaceTerm(0, "quartz", 10, true))),
					new PlaceStrength(null, 1, weight, BigDecimal.ONE, false,
						List.of(new PlaceTerm(0, "quartz", 1, true)))
				));
			final SourceStrength other = new SourceStrength(List.of(1), new BigDecimal("2"), false, null, false,
				List.of(new PlaceStrength(null, 2, weight, new BigDecimal("2"), false,
					List.of(new PlaceTerm(0, "quartz", 2, true)))));
			final SourceStrength silent =
				new SourceStrength(List.of(2), BigDecimal.ZERO, false, null, false, List.of());
			final TextRank text = new TextRank(1,
				new TextQuality(1, 1, 0, 0, List.of(0), List.of(new WordMatch(0, "quartz", EXACT, 0))),
				new TextStrength(new BigDecimal("10.875"), new BigDecimal("10.25"), new BigDecimal("2"),
					List.of(own, other, silent)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, text)));
			assertEquals("""
				ranking · 1 entity on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0, 1, 2]
				  path: orderBy › relevanceText
				  TEXT · 1 in · 1 out
				  weights: text ×1.0 (schema) [source 0, place 0]
				    + 2 places without a match on this page: summary ×1.0 (schema) [source 0, place 1],\s\
				lead ×1.0 (schema) [source 2, place ?]
				    + 2 places with unknown match on this page: title ×1.0 (schema) [source 0, place ?],\s\
				name ×1.0 (schema) [source 1, place ?]
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #7 · ordering 0 rank 1 · words 1/1, exact · quality sources [0]
				    strength 10.875 · best source 10.25 · other sources 2
				    source [0] 10.25 (best)
				      text [place 0] · raw 10 · ×1.0 · 10 · terms: word 1 quartz 10*
				      place ? · raw 1 · ×1.0 · 1 · terms: word 1 quartz 1*
				    source [1] 2
				      place ? · raw 2 · ×1.0 · 2 · terms: word 1 quartz 2*
				    source [2] 0 · no place detail
				    words: word 1 "quartz" EXACT
				""".stripTrailing(), ranking.toString());
		}

		/** A hit without a place id confirms no place, so a page that hits only such places confirms no weight. */
		@Test
		@DisplayName("Reports no confirmed match when only places without an id are hit")
		void shouldReportNoConfirmedMatchWhenOnlyPlacesWithoutIdsAreHit() {
			final BigDecimal weight = new BigDecimal("1.0");
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of(
				new PolicyPlace(0, 0, null, ATTRIBUTE, null, "summary", weight, SCHEMA),
				new PolicyPlace(0, null, null, ATTRIBUTE, null, "title", weight, SCHEMA),
				new PolicyPlace(0, null, null, ATTRIBUTE, null, "subtitle", weight, SCHEMA)
			));
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final SourceStrength source = new SourceStrength(List.of(0), BigDecimal.TEN, true, null, false, List.of(
				new PlaceStrength(null, 10, weight, BigDecimal.TEN, false,
					List.of(new PlaceTerm(0, "quartz", 10, true)))
			));
			final TextRank text = new TextRank(1,
				new TextQuality(1, 1, 0, 0, List.of(0), List.of(new WordMatch(0, "quartz", EXACT, 0))),
				new TextStrength(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO, List.of(source)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, text)));
			assertEquals("""
				ranking · 1 entity on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0]
				  path: orderBy › relevanceText
				  TEXT · 1 in · 1 out
				  weights: no confirmed match on this page
				    + 1 place without a match on this page: summary ×1.0 (schema) [source 0, place 0]
				    + 2 places with unknown match on this page: title ×1.0 (schema) [source 0, place ?],\s\
				subtitle ×1.0 (schema) [source 0, place ?]
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #7 · ordering 0 rank 1 · words 1/1, exact · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best)
				      place ? · raw 10 · ×1.0 · 10 · terms: word 1 quartz 10*
				    words: word 1 "quartz" EXACT
				""".stripTrailing(), ranking.toString());
		}

		/** Rows of different orderings are not compared, and the next pair of one ordering still is. */
		@Test
		@DisplayName("Explains a decision only between rows of the same ordering")
		void shouldSkipDecisionWhenAdjacentRowsComeFromDifferentOrderings() {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of());
			final List<RankingSegment> segments = List.of(
				new RankingSegment(0, null, "orderBy(relevanceText())", 1, true, 1, 1, true, List.of(0)),
				new RankingSegment(1, null, "orderBy(relevanceText())", null, true, 2, 2, true, List.of(1))
			);
			final List<RankingOrdering> orderings = List.of(
				new RankingOrdering(0, "orderBy › segments › segment[0] › orderBy › relevanceText", RANKED, 0,
					List.of(0), List.of(new RankingStep(TEXT, 3, 3, policy))),
				new RankingOrdering(1, "orderBy › segments › segment[1] › orderBy › relevanceText", RANKED, 1,
					List.of(0), List.of(new RankingStep(TEXT, 2, 2, policy)))
			);
			final RankingExplanation ranking = new RankingExplanation(segments, orderings, List.of(
				placedIn(rankingTextRow(1, 1, 0, 0, "10"), 0, 0, 1),
				placedIn(rankingTextRow(2, 1, 0, 1, "10"), 1, 1, 1),
				placedIn(rankingTextRow(3, 1, 0, 1, "5"), 1, 1, 2)
			));
			assertEquals("""
				ranking · 3 entities on the page · 2 segments · 2 orderings
				segment 0 · orderBy(relevanceText()) · limit 1 · positions 1-1 · took 1, complete · orderings [0]
				segment 1 · orderBy(relevanceText()) · positions 2-3 · took 2, complete · orderings [1]
				relevanceText · ordering 0 · RANKED · segment 0 · sources [0]
				  path: orderBy › segments › segment[0] › orderBy › relevanceText
				  TEXT · 3 in · 3 out
				  weights: none on this page
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				relevanceText · ordering 1 · RANKED · segment 1 · sources [0]
				  path: orderBy › segments › segment[1] › orderBy › relevanceText
				  TEXT · 2 in · 2 out
				  weights: none on this page
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #1 · segment 0 · ordering 0 rank 1 · words 1/?, exact · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				  2. #2 · segment 1 · ordering 1 rank 1 · words 1/?, inexact 1 · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best) · before reference factor 20 · no place detail
				    same quality, decided by strength: 10 vs 5
				  3. #3 · segment 1 · ordering 1 rank 2 · words 1/?, inexact 1 · quality sources [0]
				    strength 5 · best source 5 · other sources 0
				    source [0] 5 (best) · before reference factor 10 · no place detail
				""".stripTrailing(), ranking.toString());
		}

		/** A matched reference attribute is labelled through its reference in the weights and in the place row. */
		@Test
		@DisplayName("Labels a matched reference attribute by its reference")
		void shouldLabelReferenceAttributeWhenItsPlaceIsHit() {
			final BigDecimal weight = new BigDecimal("2.0");
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of(
				new PolicyPlace(0, 0, null, REFERENCE_ATTRIBUTE, "labels", "name", weight, SCHEMA)
			));
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final SourceStrength source = new SourceStrength(List.of(0), BigDecimal.TEN, true, null, false, List.of(
				new PlaceStrength(0, 5, weight, BigDecimal.TEN, false, List.of(new PlaceTerm(0, "quartz", 5, true)))
			));
			final TextRank text = new TextRank(1,
				new TextQuality(1, 1, 0, 0, List.of(0), List.of(new WordMatch(0, "quartz", EXACT, 0))),
				new TextStrength(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO, List.of(source)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, text)));
			assertEquals("""
				ranking · 1 entity on the page · 1 ordering
				relevanceText · ordering 0 · RANKED · sources [0]
				  path: orderBy › relevanceText
				  TEXT · 1 in · 1 out
				  weights: labels.name ×2.0 (schema) [source 0, place 0]
				  strength rule: best + 0.3 × the rest · reference target × 0.5 · engine rounds to 1/8 point and caps
				entities
				  1. #7 · ordering 0 rank 1 · words 1/1, exact · quality sources [0]
				    strength 10 · best source 10 · other sources 0
				    source [0] 10 (best)
				      labels.name [place 0] · raw 5 · ×2.0 · 10 · terms: word 1 quartz 5*
				    words: word 1 "quartz" EXACT
				""".stripTrailing(), ranking.toString());
		}

		/** A take cut short by the full page names its first position and stays partial below the limit. */
		@Test
		@DisplayName("Prints a partial take below the segment limit")
		void shouldPrintFirstPositionWhenPageFillsBeforeTheLimit() {
			final RankingSegment segment = new RankingSegment(0, null, "orderBy(attributeNatural('code',DESC))", 3,
				true, 1, 2, false, List.of());
			final RankingExplanation ranking = new RankingExplanation(List.of(segment), List.of(), List.of(
				new RankingEntity(1, 1, 0, null, new AttributePosition("code", 1, "B"), null),
				new RankingEntity(2, 2, 0, null, new AttributePosition("code", 2, "A"), null)
			));
			assertEquals("""
				ranking · 2 entities on the page · 1 segment
				segment 0 · orderBy(attributeNatural('code',DESC)) · limit 3 · from position 1 · took 2, partial\s\
				· orderings []
				entities
				  1. #1 · segment 0 · code 1 (value 'B')
				  2. #2 · segment 0 · code 2 (value 'A')
				""".stripTrailing(), ranking.toString());
		}

		/** A reportable attribute value prints in the same form as a query argument. */
		@ParameterizedTest(name = "{0}")
		@MethodSource("io.evitadb.api.requestResponse.extraResult.RankingExplanationTest#reportableAttributeValues")
		@DisplayName("Prints a reported attribute value in its query form")
		void shouldPrintAttributeValueWhenItsTypeIsReportable(@Nonnull Serializable value, @Nonnull String printed) {
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(),
				List.of(new RankingEntity(7, 1, null, null, new AttributePosition("code", 1, value), null)));
			assertEquals("""
				ranking · 1 entity on the page
				entities
				  1. #7 · code 1 (value %s)
				""".formatted(printed).stripTrailing(), ranking.toString());
		}
	}

	/** Rejects records that contradict themselves, naming the segment, entity or ordering at fault. */
	@Nested
	@DisplayName("Contradicting records")
	class ContradictingRecords {

		/** Segment outcomes must agree with the recorded reach state, limit and position range. */
		@ParameterizedTest(name = "{0}")
		@MethodSource("io.evitadb.api.requestResponse.extraResult.RankingExplanationTest#contradictorySegments")
		@DisplayName("Names a segment with inconsistent execution counts")
		void shouldNameSegmentWhenItsOutcomeContradictsItsState(@Nonnull RankingSegment segment) {
			final RankingExplanation ranking = new RankingExplanation(List.of(segment), List.of(), List.of());
			assertEquals("Ranking segment 3 has an inconsistent outcome.",
				assertThrows(GenericEvitaInternalError.class, ranking::toString).getMessage());
		}

		/** A single malformed placement fails even when there is no adjacent row. */
		@Test
		@DisplayName("Names the entity and ordering when its placement evidence is malformed")
		void shouldRejectMalformedRowsWhenTheyHaveNoComparisonPartner() {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of());
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final TextRank text = rankingTextRow(7, 1, 0, 0, "10").text();
			assertAll(
				() -> assertEquals("Ranking entity #7 has inconsistent placement evidence for ordering 0.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(),
						List.of(order), List.of(new RankingEntity(7, 1, null, 0, null, null))).toString())
						.getMessage()),
				() -> assertEquals("Ranking entity #7 has no text policy for ordering 4.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(),
						List.of(order), List.of(new RankingEntity(7, 1, null, 4, null, text))).toString())
						.getMessage()),
				() -> assertEquals("Ranking entity #7 has inconsistent placement evidence for ordering null.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(), List.of(),
						List.of(new RankingEntity(7, 1, null, null, null, text))).toString()).getMessage()),
				() -> assertEquals("Ranking entity #7 has inconsistent placement evidence for ordering 0.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(),
						List.of(order), List.of(new RankingEntity(7, 1, null, 0,
							new AttributePosition("code", 1, "A"), text))).toString()).getMessage()),
				() -> assertEquals("Ranking entity #7 has invalid attribute evidence for ordering null.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(),
						List.of(), List.of(new RankingEntity(7, 1, null, null,
							new AttributePosition("code", 0, "A"), null))).toString()).getMessage()),
				() -> assertEquals("Ranking entity #7 has invalid attribute evidence for ordering null.",
					assertThrows(GenericEvitaInternalError.class, () -> new RankingExplanation(List.of(),
						List.of(), List.of(new RankingEntity(7, 1, null, null,
							new AttributePosition(" ", 1, "A"), null))).toString()).getMessage())
			);
		}

		/** A slot cannot carry place evidence without a source ID, whether its place ID is known or not. */
		@ParameterizedTest(name = "place id {0}")
		@NullSource
		@ValueSource(ints = 0)
		@DisplayName("Names the ordering when place evidence cannot be assigned to a source")
		void shouldNameOrderingWhenAPlaceHasNoSourceQualifier(@Nullable Integer placeId) {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of());
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", RANKED, null,
				List.of(0), List.of(new RankingStep(TEXT, 1, 1, policy)));
			final PlaceStrength place = new PlaceStrength(placeId, 10, BigDecimal.ONE, BigDecimal.TEN, false,
				List.of(new PlaceTerm(0, "quartz", 10, true)));
			final SourceStrength source =
				new SourceStrength(List.of(), BigDecimal.TEN, true, null, false, List.of(place));
			final TextStrength strength =
				new TextStrength(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO, List.of(source));
			final TextQuality quality = new TextQuality(1, 1, 0, 0, List.of(0),
				List.of(new WordMatch(0, "quartz", EXACT, 0)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order),
				List.of(new RankingEntity(7, 1, null, 0, null, new TextRank(1, quality, strength))));
			assertEquals("Ranking ordering 0 has place evidence without a source qualifier.",
				assertThrows(GenericEvitaInternalError.class, ranking::toString).getMessage());
		}

		/** A reference attribute place cannot be labelled without the name of its reference. */
		@Test
		@DisplayName("Rejects a reference attribute place without its reference")
		void shouldRejectReferenceAttributeWhenItHasNoReference() {
			final TextPolicy policy = new TextPolicy(new BigDecimal("0.3"), new BigDecimal("0.5"), List.of(
				new PolicyPlace(0, 0, null, REFERENCE_ATTRIBUTE, null, "name", null, SCHEMA)
			));
			final RankingOrdering order = new RankingOrdering(0, "orderBy › relevanceText", NONE_MATCHED, null,
				List.of(0), List.of(new RankingStep(TEXT, null, 0, policy)));
			final RankingExplanation ranking = new RankingExplanation(List.of(), List.of(order), List.of());
			assertEquals("A ranking reference attribute needs its reference.",
				assertThrows(GenericEvitaInternalError.class, ranking::toString).getMessage());
		}
	}
}
