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

package io.evitadb.api.functional.fulltext;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CollapsedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CombinedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrence;
import io.evitadb.dataType.Scope;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.KeyBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.PlaceBreakdown;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.PlanPreference;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.opentest4j.AssertionFailedError;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.functional.fulltext.FulltextRankingFixtures.LIVE_KEYS;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.EXACT;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.OVERALL;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.*;
import static io.evitadb.core.query.QueryPlanningTestSupport.context;
import static io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp.DEEP;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises ranking telemetry through real query responses. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Ranking telemetry")
class RankingTelemetryFunctionalTest implements EvitaTestSupport {

	/** Catalog of text, reference and segment ranking examples. */
	private static final String DATASET = "rankingTelemetry";

	/** Extends the ranking fixtures with tied page keys and an empty collection. */
	@DataSet(DATASET)
	void setUp(@Nonnull Evita evita) {
		FulltextRankingFixtures.defineRankingExplanation(evita, TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute("globalCode", String.class, attribute -> attribute.uniqueGlobally()).updateVia(session);
			for (final String type : new String[]{"WideItem", "WideLabel"}) {
				session.defineEntitySchema(type).withoutGeneratedPrimaryKey().withGlobalAttribute("globalCode")
					.updateVia(session);
			}
			session.upsertEntity(session.createNewEntity("WideItem", 37).setAttribute("globalCode", "Item"));
			session.upsertEntity(session.createNewEntity("WideLabel", 82).setAttribute("globalCode", "Label"));
			session.defineEntitySchema("WeightedCopy").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute(
					"title", String.class, attribute -> attribute.localized().searchableInScope(Scope.values())
				)
				.withAttribute("body", String.class, attribute -> attribute.localized()
					.searchableInScope(Scope.values())
					.searchWeight(new BigDecimal("0.125")))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("WeightedCopy", 1)
				.setAttribute("title", Locale.ENGLISH, "quartz").setAttribute("body", Locale.ENGLISH, "plain"));
			session.upsertEntity(session.createNewEntity("WeightedCopy", 2).setScope(Scope.ARCHIVED)
				.setAttribute("title", Locale.ENGLISH, "plain").setAttribute("body", Locale.ENGLISH, "quartz"));

			// A weight of one eighth turns the mapped target's odd raw impact into odd fixed-point strength.
			session.getEntitySchemaOrThrowException("ItemBlock").openForWrite()
				.withAttribute("text", String.class, attribute -> attribute.searchWeight(new BigDecimal("0.125")))
				.updateVia(session);
			for (final String type : new String[]{"RankedPage", "EmptyText"}) {
				session.defineEntitySchema(type).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("text", String.class, attribute -> attribute.localized().searchable())
					.withAttribute("code", String.class, attribute -> attribute.sortable())
					.updateVia(session);
			}
			final int[] frequencies = {4, 3, 2, 2, 1, 0};
			for (int i = 0; i < frequencies.length; i++) {
				final int frequency = frequencies[i];
				session.upsertEntity(session.createNewEntity("RankedPage", i + 1)
					.setAttribute("text", Locale.ENGLISH,
						("quartz ".repeat(frequency) + "plain ".repeat(5 - frequency)).trim())
					.setAttribute("code", String.valueOf((char) ('A' + i))));
			}
		});
	}

	/** Checks evidence emitted by the text sorter. */
	@Nested
	@DisplayName("Text rank on the executed page")
	class TextRanks {

		/** A ranking-only request explains the actual score and tie-break of every returned key. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Attaches the ranking to the executed sort step")
		void shouldAttachRankingWhenOnlyRankingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = rankedPage(require(queryTelemetry(textRanking())));
				final EvitaResponse<EntityReference> response = run(session, query);
				final QueryTelemetry root = response.getExtraResult(QueryTelemetry.class);
				assertNull(root.getTextMatching());
				final QueryTelemetry execution = root.getSteps().stream()
					.filter(step -> step.getOperation() == EXECUTION).findFirst().orElseThrow();
				final QueryTelemetry sort = execution.getSteps().stream()
					.filter(step -> step.getOperation() == EXECUTION_SORT_AND_SLICE).findFirst().orElseThrow();
				assertNotNull(sort.getRanking(), "The executed sort step must carry the requested ranking");
				final RankingExplanation ranking = ranking(response);
				assertSame(ranking, sort.getRanking());
				assertTrue(ranking.segments().isEmpty());
				assertEquals(1, ranking.orderings().size());
				final RankingOrdering ordering = ranking.orderings().getFirst();
				assertEquals(0, ordering.ordering());
				assertNull(ordering.segment());
				assertEquals(RANKED, ordering.status());
				assertEquals("orderBy › relevanceText", ordering.path());
				assertEquals(List.of(0), ordering.sources());
				final RankingStep step = ordering.steps().getFirst();
				assertEquals(List.of(step), ordering.steps());
				assertEquals(StepKind.TEXT, step.kind());
				assertEquals(5, step.entitiesIn());
				assertEquals(5, step.entitiesOut());
				assertEquals(new BigDecimal("0.3"), step.policy().otherPlacesShare());
				assertEquals(new BigDecimal("0.5"), step.policy().referenceTargetFactor());
				final PolicyPlace place = step.policy().places().getFirst();
				assertEquals("text", place.name());
				assertEquals(new BigDecimal("1.0"), place.weight());
				assertEquals(WeightOrigin.SCHEMA, place.weightFrom());
				assertEquals(keys(response), ranking.entities().stream().map(RankingEntity::primaryKey).toList());

				final QueryPlan plan = executePlan(evita, session, query);
				final OrderingOccurrence occurrence = plan.getOrderingOccurrences().getFirst();
				final int[] candidates = filteredKeys(plan);
				final long[] composite = FulltextScoreCombiner.combine(
					candidates, occurrence.accessors(), occurrence.policy(), occurrence.weights()
				).composites();
				final List<Integer> expectedOrder = Arrays.stream(candidates).boxed().sorted((a, b) -> {
					final int compared = Long.compareUnsigned(
						composite[Arrays.binarySearch(candidates, b)], composite[Arrays.binarySearch(candidates, a)]
					);
					return compared == 0 ? Integer.compare(a, b) : compared;
				}).toList();
				assertEquals(expectedOrder, keys(response));
				assertEquals(
					composite[Arrays.binarySearch(candidates, 3)], composite[Arrays.binarySearch(candidates, 4)]
				);
				assertTrue(expectedOrder.indexOf(3) < expectedOrder.indexOf(4));
				assertPublishedRanks(response, candidates, composite);
			});
		}

		/** Formula place and word details reconstruct the evidence of the written key. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports the place, word and term evidence of an own search")
		void shouldReportPlaceTermsWhenOneSearchUsesTwoPlaces(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = ownPlaces(require(page(1, 1), queryTelemetry(textRanking())));
				final RankingEntity entity = ranking(run(session, query)).entities().getFirst();
				final CombinedScores scores = explain(evita, session, query, entity.primaryKey());
				final FormulaScores formula = assertInstanceOf(FormulaScores.class, scores.slots().getFirst());
				final TextRank text = entity.text();
				final List<PlaceStrength> places = text.strength().sources().getFirst().places();
				assertEquals(2, places.size());
				assertFormulaWords(text.quality(), formula);
				assertFormulaPlaces(places, formula);
				for (final PlaceStrength place : places) {
					assertNotNull(place.place());
					assertTrue(place.raw() > 0);
					assertTrue(place.units().signum() > 0);
					assertEquals(new BigDecimal("1.0"), place.weight());
					assertEquals(1, place.terms().stream().filter(PlaceTerm::winner).count());
					assertEquals("quartz", place.terms().getFirst().term());
				}
			});
		}

		/** Selectors keep independent strengths and name the slot that supplied quality. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports independent strengths and winning quality for two slots")
		void shouldKeepIndependentStrengthsWhenSelectorsDiffer(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = ownSlots(require(page(1, 1), queryTelemetry(textRanking())));
				final RankingEntity entity = ranking(run(session, query)).entities().getFirst();
				final CombinedScores scores = explain(evita, session, query, entity.primaryKey());
				final TextRank text = entity.text();
				final List<SourceStrength> sources = text.strength().sources();
				assertEquals(2, sources.size());
				assertEquals(1, sources.stream().filter(SourceStrength::best).count());
				assertEquals(scores.strengthSlot()[0], IntStream.range(0, sources.size())
					.filter(slot -> sources.get(slot).best()).findFirst().orElseThrow());
				assertEquals(scores.strengthSum()[0] - scores.bestStrength()[0], fixed(text.strength().others()));
				assertEquals(sources.get(scores.qualitySlot()[0]).sources(), text.quality().sources());
				assertEquals(
					List.of(0, 1), sources.stream().flatMap(source -> source.sources().stream()).sorted().toList()
				);
			});
		}

		/** A collapsed slot follows its two recorded winners across live and archived copies. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Follows the quality and strength copies of a collapsed slot")
		void shouldUseWinningCopiesWhenBothScopesPrepareTheSameSearch(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = scopedCopies(require(queryTelemetry(textRanking())));
				final List<RankingEntity> entities = ranking(run(session, query)).entities();
				for (final int key : new int[]{1, 8}) {
					final TextRank text = entity(entities, key).text();
					final CombinedScores combined = explain(evita, session, query, key);
					final CollapsedScores slot = assertInstanceOf(CollapsedScores.class, combined.slots().getFirst());
					final FormulaScores quality = assertInstanceOf(
						FormulaScores.class, slot.copies().get(slot.qualityCopy()[0])
					);
					final FormulaScores strength = assertInstanceOf(
						FormulaScores.class, slot.copies().get(slot.strengthCopy()[0])
					);
					assertFormulaWords(text.quality(), quality);
					assertFormulaPlaces(text.strength().sources().getFirst().places(), strength);
				}
			});
		}

		/** Later copies can supply a place weight even when the first copy retained no terms there. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Fills a missing policy weight from a later copy of the same search")
		void shouldFillPolicyWeightWhenTheFirstCopyRetainsNoTerm(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation ranking = ranking(run(session, query(collection("WeightedCopy"),
					filterBy(scope(Scope.values()), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())))));
				final RankingOrdering ordering = ranking.orderings().getFirst();
				assertEquals(List.of(0), ordering.sources());
				final List<PolicyPlace> places = ordering.steps().getFirst().policy().places();
				assertEquals(List.of("body", "title"), places.stream().map(PolicyPlace::name).toList());
				final PolicyPlace body = places.getFirst();
				final PlaceStrength strength = source(entity(ranking.entities(), 2), 0).places().getFirst();
				assertEquals(new BigDecimal("0.125"), strength.weight());
				assertEquals(new BigDecimal("0.125"), body.weight());
				assertEquals(strength.place(), body.place());
				assertEquals(WeightOrigin.SCHEMA, body.weightFrom());
			});
		}

		/** A ranked owner can have a masked reference contribution beside its own scoring slot. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports reference masking without reference places or words")
		void shouldReportMaskWhenReferenceUnionScoresButNoRowMatches(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation ranking =
					ranking(run(session, directReference(require(queryTelemetry(textRanking())))));
				final SourceStrength masked = source(entity(ranking.entities(), 3), 0);
				assertTrue(masked.maskedOut());
				assertEquals(0, fixed(masked.strength()));
				assertNull(masked.beforeReferenceFactor());
				assertTrue(masked.places().isEmpty());
				for (final int key : new int[]{1, 4}) {
					final SourceStrength source = source(entity(ranking.entities(), key), 0);
					assertFalse(source.maskedOut());
					assertTrue(source.places().isEmpty());
				}
				final TextQuality quality = entity(ranking.entities(), 4).text().quality();
				assertEquals(List.of(0), quality.sources());
				assertTrue(quality.words().isEmpty());
				assertNull(quality.wordsAsked());
			});
		}

		/** A mapped target publishes its exact strength before applying the half-up reference factor. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports pre-factor strength and rounds mapped reference scores half up")
		void shouldRoundHalfUpWhenMappedReferenceStrengthIsOdd(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query targetQuery = query(collection("ItemBlock"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("quartz ", inAttribute("text"))));
				final QueryPlan targetPlan = executePlan(evita, session, targetQuery);
				final Map<?, FulltextScoreAccessor> targetSources =
					FulltextScoreCombiner.findSources(executedFilter(targetPlan));
				assertEquals(1, targetSources.size());
				final long[] target = targetSources.values().iterator().next()
					.getFulltextScores(new int[]{104, 106}, Map.of()).composites();
				final int before = FulltextScoringPolicy.strength(target[0]);
				assertEquals(0, target[1], "Target 106 has no quartz and must supply no score");
				assertEquals(1, before % 2, "Target 104 must exercise half-up rounding");
				final int credited = (before + 1) / 2;

				final RankingExplanation ranking = ranking(run(session,
					mappedReferences(require(queryTelemetry(textRanking())))));
				for (final int key : new int[]{1, 4}) {
					final RankingEntity ranked = entity(ranking.entities(), key);
					final TextRank text = ranked.text();
					assertTrue(text.quality().words().isEmpty());
					assertNull(text.quality().wordsAsked());
					assertEquals(2, text.strength().sources().size());
					for (final int id : new int[]{0, 1}) {
						// Owner 4 references 104 directly. Owner 1 references member 106 in group 104.
						final boolean hasTarget = key == 4 ? id == 0 : id == 1;
						final SourceStrength source = source(ranked, id);
						assertEquals(hasTarget ? before : 0, fixed(source.beforeReferenceFactor()));
						assertEquals(hasTarget ? credited : 0, fixed(source.strength()));
						assertEquals(hasTarget, source.best());
						assertTrue(source.places().isEmpty());
						assertFalse(source.maskedOut());
					}
					assertEquals(credited, fixed(text.strength().best()));
					assertEquals(0, fixed(text.strength().others()));
					assertEquals(credited, fixed(text.strength().total()));
					assertEquals((target[0] & FulltextScoringPolicy.QUALITY_MASK) |
						(long) credited << FulltextScoringPolicy.STRENGTH_SHIFT, pack(text));
				}
			});
		}

		/** The segment predicate supplies totals through its local-only source id. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports segment predicate scores at source level")
		void shouldReportOnlyTotalsWhenSegmentPredicateSuppliesText(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("RankedPage"), filterBy(entityLocaleEquals(Locale.ENGLISH)),
					orderBy(segments(segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())))),
					require(page(1, 1), queryTelemetry(textRanking())));
				final RankingExplanation ranking = ranking(run(session, query));
				assertEquals(entityHaving(textMatches("quartz ")).toString(), ranking.segments().getFirst().filter());
				final TextRank text = ranking.entities().getFirst().text();
				assertEquals(List.of(0), text.quality().sources());
				assertNull(text.quality().wordsAsked());
				assertTrue(text.quality().words().isEmpty());
				final SourceStrength source = text.strength().sources().getFirst();
				assertTrue(source.places().isEmpty());
				assertTrue(source.strength().signum() > 0);
				assertNull(source.beforeReferenceFactor());
				assertFalse(source.maskedOut());
			});
		}
	}

	/** Exercises reach, slicing and non-text placement. */
	@Nested
	@DisplayName("Segments and ordering outcomes")
	class Outcomes {

		/** Segment execution and attribute placement stay aligned through paging and stripping. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports text and attribute placements across segments and slices")
		void shouldDescribePlacementWhenSegmentsAndSlicesOverlap(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation full =
					ranking(run(session, segmented(require(queryTelemetry(textRanking())))));
				final RankingSegment first = full.segments().getFirst();
				assertEquals(0, first.segment());
				assertEquals(2, first.limit());
				assertTrue(first.reached());
				assertEquals(1, first.firstPosition());
				assertEquals(2, first.entitiesTaken());
				assertEquals(true, first.complete());
				assertEquals(List.of(0), first.orderings());
				assertEquals(List.of(), full.segments().getLast().orderings());
				assertEquals(3, full.segments().getLast().firstPosition());
				assertEquals("orderBy › segments › segment[0] › orderBy › relevanceText",
					full.orderings().getFirst().path());
				assertEquals(List.of(1, 2, 5, 4, 3), full.entities().stream().map(RankingEntity::primaryKey).toList());
				assertEquals(List.of(1, 2, 3, 4, 5), full.entities().stream().map(RankingEntity::position).toList());
				for (int i = 2; i < full.entities().size(); i++) {
					final RankingEntity entity = full.entities().get(i);
					assertEquals(1, entity.segment());
					assertNull(entity.text());
					assertEquals(new AttributePosition("code", i - 1, List.of("E", "D", "C").get(i - 2)),
						entity.attribute());
				}
				final RankingExplanation firstPage = ranking(run(session,
					segmented(require(page(1, 1), queryTelemetry(textRanking())))));
				final RankingSegment later = firstPage.segments().getLast();
				assertFalse(later.reached());
				assertNull(later.firstPosition());
				assertNull(later.entitiesTaken());
				assertNull(later.complete());
				final RankingExplanation strip = ranking(run(session,
					segmented(require(strip(1, 2), queryTelemetry(textRanking())))));
				assertEquals(full.entities().subList(1, 3), strip.entities());
			});
		}

		/** Statuses and policies also describe orderings that never rank a key. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports skipped, source-free and absent relevance orders")
		void shouldExplainStatusWhenRelevanceDoesNotRank(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation skipped = ranking(run(session,
					rankedPage(require(strip(100, 1), queryTelemetry(textRanking())))));
				assertTrue(skipped.entities().isEmpty());
				final RankingOrdering ordering = skipped.orderings().getFirst();
				assertEquals(NOT_REACHED, ordering.status());
				final RankingStep step = ordering.steps().getFirst();
				assertNull(step.entitiesIn());
				assertNull(step.entitiesOut());
				assertEquals(List.of("text"), step.policy().places().stream().map(PolicyPlace::name).toList());
				final RankingExplanation mappedSkipped = ranking(run(session,
					mappedReferences(require(strip(100, 1), queryTelemetry(textRanking())))));
				assertTrue(mappedSkipped.entities().isEmpty());
				assertEquals(NOT_REACHED, mappedSkipped.orderings().getFirst().status());
				assertNotNull(mappedSkipped.orderings().getFirst().steps().getFirst().policy());
				final RankingExplanation sourceFree = ranking(run(session, query(collection("RankedPage"),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())))));
				assertEquals(NO_TEXT_SOURCE, sourceFree.orderings().getFirst().status());
				assertNull(sourceFree.orderings().getFirst().steps().getFirst().policy());
				final RankingExplanation unordered = ranking(run(session,
					query(collection("RankedPage"), require(queryTelemetry(textRanking())))));
				assertTrue(unordered.orderings().isEmpty());
				assertEquals(6, unordered.entities().size());
				for (final RankingEntity entity : unordered.entities()) {
					assertNull(entity.ordering());
					assertNull(entity.attribute());
					assertNull(entity.text());
				}
			});
		}

		/** A catalog-wide page publishes the same real primary keys as its entity references. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports response primary keys on an offset page across collections")
		void shouldPublishResponseKeysWhenTheQuerySpansCollections(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(attributeInSet("globalCode", "Item", "Label"));
				final EvitaResponse<EntityReference> full = run(session, query(filter));
				assertEquals(List.of(37, 82), keys(full).stream().sorted().toList());
				final EvitaResponse<EntityReference> offset = run(session,
					query(filter, require(strip(1, 1), queryTelemetry(textRanking()))));
				assertEquals(2, offset.getTotalRecordCount());
				assertEquals(keys(full).subList(1, 2), keys(offset));
				final List<RankingEntity> placed = ranking(offset).entities();
				assertEquals(List.of(2), placed.stream().map(RankingEntity::position).toList());
				assertEquals(keys(offset), placed.stream().map(RankingEntity::primaryKey).toList());
			});
		}

		/** An ordering the chain reaches without ranking a key reports why, with counts only where they exist. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports an exhausted window, an out-of-scope input and unscored candidates")
		void shouldPublishStatusWhenReachedOrderingRanksNoKey(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation exhausted = ranking(run(session, query(collection("Scopes"),
					filterBy(scope(Scope.LIVE, Scope.ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
						textMatches("quartz ")),
					orderBy(segments(
						segment(orderBy(entityPrimaryKeyNatural(ASC), relevanceText()), limit(1)),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))),
					require(page(1, 3), queryTelemetry(textRanking())))));
				final RankingExplanation outsideScope = ranking(run(session, query(collection("Scopes"),
					filterBy(scope(Scope.LIVE, Scope.ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
						entityPrimaryKeyInSet(3), textMatches("quartz ")),
					orderBy(inScope(Scope.LIVE, relevanceText())),
					require(page(1, 1), queryTelemetry(textRanking())))));
				final RankingExplanation unscored = ranking(run(session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH),
						or(textMatches("quartz ", inAttribute("text")), entityPrimaryKeyInSet(5, 6))),
					orderBy(segments(
						segment(entityHaving(entityPrimaryKeyInSet(5, 6)), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))),
					require(page(1, 2), queryTelemetry(textRanking())))));

				assertAll(
					() -> assertUnranked(exhausted, NO_WINDOW, null),
					() -> assertUnranked(outsideScope, NOTHING_IN_SCOPE, null),
					() -> assertUnranked(unscored, NONE_MATCHED, 0)
				);
			});
		}

		/** Both short-circuit and executed empty plans return a requested record. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps an empty record when either empty plan reaches the response")
		void shouldAttachRecordWhenNoEntityIsReturned(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation missingReference = ranking(run(session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), referenceHaving("r", entityPrimaryKeyInSet(9999)),
						textMatches("quartz ")),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())))));
				final RankingExplanation emptyCollection = ranking(run(session, query(collection("EmptyText"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())))));
				final RankingExplanation excludedMatches = ranking(run(session, query(collection("RankedPage"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz "),
						not(entityPrimaryKeyInSet(1, 2, 3, 4, 5))),
					orderBy(relevanceText()), require(queryTelemetry(textRanking())))));

				assertAll(
					// the short-circuited plan publishes neither a segment nor an ordering
					() -> assertEquals(List.of(), missingReference.segments()),
					() -> assertEquals(List.of(), statuses(missingReference)),
					// an executed plan over a collection without indexed text retains no source
					() -> assertEquals(List.of(NO_TEXT_SOURCE), statuses(emptyCollection)),
					// a retained source over an empty result is never invoked
					() -> assertEquals(List.of(NOT_REACHED), statuses(excludedMatches)),
					() -> assertEquals(List.of(), missingReference.entities()),
					() -> assertEquals(List.of(), emptyCollection.entities()),
					() -> assertEquals(List.of(), excludedMatches.entities())
				);
			});
		}
	}

	/** Verifies presence, parity and isolation from other telemetry requests. */
	@Nested
	@DisplayName("Collection and query parity")
	class CollectionParity {

		/** Alternative verification runs leave exactly one live execution and one ranking record. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Records only the executed plan when debug verifies alternatives")
		void shouldKeepOneRankingWhenAlternativePlansAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingExplanation baseline =
					ranking(run(session, rankedPage(require(queryTelemetry(textRanking())))));
				final EvitaResponse<EntityReference> verified = run(session, rankedPage(require(
					queryTelemetry(textRanking()),
					debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)
				)));
				assertEquals(1, nodes(verified.getExtraResult(QueryTelemetry.class))
					.filter(step -> step.getOperation() == EXECUTION).count());
				assertEquals(baseline, ranking(verified));
			});
		}

		/** Only a ranking telemetry child enables the record. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Omits the record unless ranking is a telemetry child")
		void shouldOmitRankingWhenTheTelemetryChildIsAbsent(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final Require requirements : List.of(require(queryTelemetry()), require(queryTelemetry(plan())),
					require(queryTelemetry(textMatching())), require(textRanking()))) {
					final Query query = rankedPage(requirements);
					assertEquals(0, nodes(run(session, query).getExtraResult(QueryTelemetry.class))
						.filter(step -> step.getRanking() != null).count(), query::toString);
				}
			});
		}

		/** A ranking card adds only the expected source and word links to the executed fulltext caption. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Adds only the source and word links to the fulltext card")
		void shouldOnlyAddEvidenceLinksWhenRankingCollectsThePlan(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryTelemetry plain = run(session, rankedPage(require(queryTelemetry(plan()))))
					.getExtraResult(QueryTelemetry.class);
				final QueryTelemetry linked = run(session, rankedPage(require(queryTelemetry(plan(), textRanking()))))
					.getExtraResult(QueryTelemetry.class);
				final String baseline = quartzCard(plain.getPlan());
				assertEquals("FULLTEXT MATCH OF 1 TOKENS · token 1: quartz EXACT text 5", baseline);
				assertEquals(baseline.replace(" · token 1:", " · sources 0 · token 1 = word 1:"),
					quartzCard(linked.getPlan()));
				assertSameTree(plain, linked);
			});
		}

		/** The same-looking heading can belong to a different token's term payload. */
		@Test
		@DisplayName("Detects a changed token boundary even when payload resembles a heading")
		void shouldPreserveTheBoundaryWhenPayloadMimicsTheNextTokenHeading() {
			final FulltextFormula plain = captionFormula("a", "b EXACT text 1 · token 2 = word 2: c");
			final FulltextFormula linked = captionFormula("a EXACT text 1 · token 2 = word 2: b", "c");
			assertEquals("FULLTEXT MATCH OF 2 TOKENS · token 1: a EXACT text 1 · token 2: " +
				"b EXACT text 1 · token 2 = word 2: c EXACT text 1", plain.describeForPlan(List.of(), null));
			assertEquals(
				"FULLTEXT MATCH OF 2 TOKENS · sources 0 · token 1 = word 1: a EXACT text 1 · token 2 = word 2: " +
				"b EXACT text 1 · token 2 = word 2: c EXACT text 1",
				linked.describeForPlan(List.of(0), token -> token)
			);
			assertThrows(AssertionFailedError.class, () -> assertSameTokenPayloads(plain, linked));
		}

		/** Scores, result metrics and plan contents agree when ranking is enabled on the same query. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Preserves page keys, counts, metrics and telemetry plan")
		void shouldPreserveResultsWhenRankingIsCollected(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Require plain = require(queryTelemetry(plan()));
				final Require recorded = require(queryTelemetry(plan(), textRanking()));
				assertParity(evita, session, rankedPage(plain), rankedPage(recorded), true);
				assertParity(evita, session, ownPlaces(plain), ownPlaces(recorded), true);
				assertParity(evita, session, ownSlots(plain), ownSlots(recorded), true);
				assertParity(evita, session, scopedCopies(plain), scopedCopies(recorded), true);
				assertParity(evita, session, directReference(plain), directReference(recorded), true);
				assertParity(evita, session, mappedReferences(plain), mappedReferences(recorded), false);
				assertParity(evita, session, segmented(plain), segmented(recorded), true);

				final PlanPreference preference = PlanPreference.PREFETCH;
				final QueryPlan baselinePlan = preparePlan(evita, session,
					prefetch(require(queryTelemetry(plan()), preference.debug())));
				final EvitaResponse<EntityReference> before = baselinePlan.execute();
				final Query rankedPrefetch =
					prefetch(require(queryTelemetry(plan(), textRanking()), preference.debug()));
				final EvitaResponse<EntityReference> after = run(session, rankedPrefetch);
				preference.assertTaken(before);
				preference.assertTaken(after);
				assertEquals(keys(before), keys(after));
				assertEquals(before.getTotalRecordCount(), after.getTotalRecordCount());
				assertSameTree(before.getExtraResult(QueryTelemetry.class), after.getExtraResult(QueryTelemetry.class));
				final QueryPlan executed = preparePlan(evita, session, rankedPrefetch);
				final EvitaResponse<EntityReference> oracle = executed.execute();
				preference.assertTaken(oracle);
				assertEquals(keys(oracle), keys(after));
				assertSameTokenPayloads(executedFilter(baselinePlan), executedFilter(executed));
				final OrderingOccurrence ordering = executed.getOrderingOccurrences().getFirst();
				final int[] candidates = filteredKeys(executed);
				final long[] composites = FulltextScoreCombiner.combine(
					candidates, ordering.accessors(), ordering.policy(), ordering.weights()
				).composites();
				assertPublishedRanks(after, candidates, composites);
			});
		}
	}

	/** Pins the text form of the ranking produced by the real sorters. */
	@Nested
	@DisplayName("Text form")
	class RankingTextForm {

		/** A complete relevance page displays each strength comparison and the tied pair's primary keys. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Prints the full relevance page and its primary-key tie")
		void shouldPrintRankedPageWhenQualityAndStrengthTie(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = rankedPage(require(queryTelemetry(textRanking())));
				final RankingExplanation record = ranking(run(session, query));
				final List<RankingEntity> rows = record.entities();
				assertEquals(List.of(1, 2, 3, 4, 5), rows.stream().map(RankingEntity::primaryKey).toList());
				final List<String> totals = rows.stream().map(row -> points(row.text().strength().total())).toList();
				assertEquals(totals.get(2), totals.get(3));
				final String expected = """
					ranking · %d entities on the page · %d ordering
					%s
					entities
					%s
					    same quality, decided by strength: %s vs %s
					%s
					    same quality, decided by strength: %s vs %s
					%s
					    same quality and strength, decided by primary key: #%d before #%d
					%s
					    same quality, decided by strength: %s vs %s
					%s
					""".formatted(
					rows.size(), record.orderings().size(), quartzRankingFields(record.orderings().getFirst()),
					expectedQuartzRankingRow(rows.get(0)), totals.get(0), totals.get(1),
					expectedQuartzRankingRow(rows.get(1)), totals.get(1), totals.get(2),
					expectedQuartzRankingRow(rows.get(2)), rows.get(2).primaryKey(), rows.get(3).primaryKey(),
					expectedQuartzRankingRow(rows.get(3)), totals.get(3), totals.get(4),
					expectedQuartzRankingRow(rows.get(4))
				).stripTrailing();
				assertEquals(expected, record.toString());
			});
		}

		/** The second segment displays attribute positions and has no relevance comparison with the first. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Prints attribute values after the relevance segment")
		void shouldPrintAttributeRowsWhenSegmentChanges(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmented(require(queryTelemetry(textRanking())));
				final RankingExplanation record = ranking(run(session, query));
				final List<RankingEntity> rows = record.entities();
				assertEquals(List.of(1, 2, 5, 4, 3), rows.stream().map(RankingEntity::primaryKey).toList());
				final RankingSegment firstSegment = record.segments().getFirst();
				final RankingSegment secondSegment = record.segments().getLast();
				final RankingOrdering ordering = record.orderings().getFirst();
				final RankingEntity firstAttribute = rows.get(2);
				final RankingEntity secondAttribute = rows.get(3);
				final RankingEntity thirdAttribute = rows.get(4);
				final String expected = """
					ranking · %d entities on the page · %d segments · %d ordering
					segment %d · %s · limit %d · positions %d-%d · took %d, complete · orderings %s
					segment %d · %s · positions %d-%d · took %d, complete · orderings %s
					%s
					entities
					%s
					    same quality, decided by strength: %s vs %s
					%s
					  %d. #%d · segment %d · code %d (value '%s')
					  %d. #%d · segment %d · code %d (value '%s')
					  %d. #%d · segment %d · code %d (value '%s')
					""".formatted(
					rows.size(), record.segments().size(), record.orderings().size(),
					firstSegment.segment(), firstSegment.orderBy(), firstSegment.limit(),
					firstSegment.firstPosition(), firstSegment.firstPosition() + firstSegment.entitiesTaken() - 1,
					firstSegment.entitiesTaken(), firstSegment.orderings(),
					secondSegment.segment(), secondSegment.orderBy(), secondSegment.firstPosition(),
					secondSegment.firstPosition() + secondSegment.entitiesTaken() - 1,
					secondSegment.entitiesTaken(), secondSegment.orderings(), quartzRankingFields(ordering),
					expectedQuartzRankingRow(rows.get(0)),
					points(rows.get(0).text().strength().total()), points(rows.get(1).text().strength().total()),
					expectedQuartzRankingRow(rows.get(1)),
					firstAttribute.position(), firstAttribute.primaryKey(), firstAttribute.segment(),
					firstAttribute.attribute().position(), firstAttribute.attribute().value(),
					secondAttribute.position(), secondAttribute.primaryKey(), secondAttribute.segment(),
					secondAttribute.attribute().position(), secondAttribute.attribute().value(),
					thirdAttribute.position(), thirdAttribute.primaryKey(), thirdAttribute.segment(),
					thirdAttribute.attribute().position(), thirdAttribute.attribute().value()
				).stripTrailing();
				assertEquals(expected, record.toString());
			});
		}

		/** The telemetry text of a real response carries the record's own text as one block under the sort step. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Prints the record's text under its sort step in the telemetry tree")
		void shouldIndentRecordTextWhenTelemetryTreeIsPrinted(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final EvitaResponse<EntityReference> response =
					run(session, rankedPage(require(queryTelemetry(textRanking()))));
				final List<String> lines = response.getExtraResult(QueryTelemetry.class).toString().lines().toList();
				final List<Integer> headers = IntStream.range(0, lines.size())
					.filter(i -> lines.get(i).strip().equals("· ranking:")).boxed().toList();
				assertEquals(1, headers.size(), "The tree must print exactly one ranking block");
				final int header = headers.getFirst();
				// the block is indented two columns past the header's bullet
				final int indent = lines.get(header).indexOf('·') + 2;
				final List<String> block = ranking(response).toString().indent(indent).lines().toList();
				assertEquals(block, lines.subList(header + 1, header + 1 + block.size()));
			});
		}
	}

	/** Supplies the shared fixture's one-ordering golden, filled from that ordering's recorded numbers. */
	@Nonnull
	private static String quartzRankingFields(@Nonnull RankingOrdering ordering) {
		final RankingStep step = ordering.steps().getFirst();
		final TextPolicy policy = step.policy();
		final PolicyPlace place = policy.places().getFirst();
		return """
			relevanceText · ordering %d · RANKED%s · sources %s
			  path: %s
			  TEXT · %d in · %d out
			  weights: text ×%s (schema) [source %d, place %d]
			  strength rule: best + %s × the rest · reference target × %s · engine rounds to 1/8 point and caps
			""".formatted(
			ordering.ordering(), ordering.segment() == null ? "" : " · segment " + ordering.segment(),
			ordering.sources(), ordering.path(), step.entitiesIn(), step.entitiesOut(), place.weight().toPlainString(),
			place.source(), place.place(), policy.otherPlacesShare().toPlainString(),
			policy.referenceTargetFactor().toPlainString()
		).stripTrailing();
	}

	/** Supplies a golden row for this fixture's exact word, one source and one place. */
	@Nonnull
	private static String expectedQuartzRankingRow(@Nonnull RankingEntity entity) {
		final TextRank rank = entity.text();
		final TextQuality quality = rank.quality();
		final TextStrength strength = rank.strength();
		final SourceStrength source = strength.sources().getFirst();
		final PlaceStrength place = source.places().getFirst();
		final PlaceTerm term = place.terms().getFirst();
		final WordMatch word = quality.words().getFirst();
		return """
			  %d. #%d%s · ordering %d rank %d · words %d/%d, exact · quality sources %s
			    strength %s · best source %s · other sources %s
			    source %s %s (best)
			      text [place %d] · raw %d · ×%s · %s · terms: word %d %s %d*
			    words: word %d "%s" EXACT
			""".formatted(
			entity.position(), entity.primaryKey(), entity.segment() == null ? "" : " · segment " + entity.segment(),
			entity.ordering(), rank.rank(), quality.wordsMatched(), quality.wordsAsked(), quality.sources(),
			points(strength.total()), points(strength.best()), points(strength.others()), source.sources(),
			points(source.strength()), place.place(), place.raw(), place.weight().toPlainString(),
			points(place.units()),
			term.word() + 1, term.term(), term.impact(), word.word() + 1, word.text()
		).stripTrailing();
	}

	/** Formats a recorded strength as the ranking text prints it. */
	@Nonnull
	private static String points(@Nonnull BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

	/** Executes the public query with an entity-reference response. */
	@Nonnull
	private static EvitaResponse<EntityReference> run(@Nonnull EvitaSessionContract session, @Nonnull Query query) {
		return session.query(query, EntityReference.class);
	}

	/** Finds the unique ranking record in the telemetry tree. */
	@Nonnull
	private static RankingExplanation ranking(@Nonnull EvitaResponse<?> response) {
		final List<RankingExplanation> records = nodes(response.getExtraResult(QueryTelemetry.class))
			.map(QueryTelemetry::getRanking).filter(Objects::nonNull).toList();
		assertEquals(1, records.size(), "The executed sort step must carry the requested ranking");
		return records.getFirst();
	}

	/** Walks the timings tree even when the response did not collect any timings. */
	@Nonnull
	private static Stream<QueryTelemetry> nodes(@Nullable QueryTelemetry step) {
		return step == null ? Stream.empty() : Stream.concat(Stream.of(step), step.getSteps().stream()
			.flatMap(RankingTelemetryFunctionalTest::nodes));
	}

	/** Collects primary keys in the order returned by the query. */
	@Nonnull
	private static List<Integer> keys(@Nonnull EvitaResponse<EntityReference> response) {
		return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
	}

	/** Looks up a required ranked entity by its primary key. */
	@Nonnull
	private static RankingEntity entity(@Nonnull List<RankingEntity> entities, int key) {
		return entities.stream().filter(entity -> entity.primaryKey() == key).findFirst().orElseThrow();
	}

	/** Looks up the contribution of the requested source id. */
	@Nonnull
	private static SourceStrength source(@Nonnull RankingEntity entity, int sourceId) {
		return entity.text().strength().sources().stream().filter(source -> source.sources().contains(sourceId))
			.findFirst().orElseThrow();
	}

	/** Lists the statuses of the record's orderings in ordering id order. */
	@Nonnull
	private static List<OrderingStatus> statuses(@Nonnull RankingExplanation ranking) {
		return ranking.orderings().stream().map(RankingOrdering::status).toList();
	}

	/** Checks the single relevance ordering of a record whose page holds no text-ranked entity. */
	private static void assertUnranked(
		@Nonnull RankingExplanation ranking, @Nonnull OrderingStatus status, @Nullable Integer entitiesOut
	) {
		assertEquals(List.of(status), statuses(ranking));
		final RankingStep step = ranking.orderings().getFirst().steps().getFirst();
		assertNull(step.entitiesIn(), status::name);
		assertEquals(entitiesOut, step.entitiesOut(), status::name);
		assertNotNull(step.policy(), status::name);
		assertFalse(ranking.entities().isEmpty(), status::name);
		assertTrue(ranking.entities().stream().allMatch(entity -> entity.text() == null), status::name);
	}

	/** Executes the same query with its demand resolved from the public request. */
	@Nonnull
	private static QueryPlan executePlan(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		final QueryPlan plan = preparePlan(evita, session, query);
		plan.execute();
		return plan;
	}

	/** Plans the query with the same telemetry demand as the public request. */
	@Nonnull
	private static QueryPlan preparePlan(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		return QueryPlanner.planQuery(context(evita, TEST_CATALOG, session, query, null));
	}

	/** Reads the executed filtering formula's sorted candidate keys. */
	@Nonnull
	private static int[] filteredKeys(@Nonnull QueryPlan plan) {
		return executedFilter(plan).compute().getArray();
	}

	/** Reads the filtering formula from the executed plan. */
	@Nonnull
	private static Formula executedFilter(@Nonnull QueryPlan plan) {
		return RankingProbe.readField(QueryPlan.class, plan, "filter");
	}

	/** Compares positions and packed lanes to the production sorter and combiner for one relevance order. */
	private static void assertPublishedRanks(
		@Nonnull EvitaResponse<EntityReference> response, @Nonnull int[] candidates, @Nonnull long[] composites
	) {
		final List<RankingEntity> entities = ranking(response).entities();
		assertEquals(keys(response), entities.stream().map(RankingEntity::primaryKey).toList());
		for (int i = 0; i < entities.size(); i++) {
			final RankingEntity entity = entities.get(i);
			assertEquals(i + 1, entity.position());
			assertEquals(i + 1, entity.text().rank());
			assertEquals(0, entity.ordering());
			assertNull(entity.attribute());
			assertEquals(composites[Arrays.binarySearch(candidates, entity.primaryKey())], pack(entity.text()));
		}
	}

	/** Computes the engine's independent score tree for one key. */
	@Nonnull
	private static CombinedScores explain(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query, int key
	) {
		final OrderingOccurrence occurrence = executePlan(evita, session, query).getOrderingOccurrences().getFirst();
		return FulltextScoreCombiner.explain(
			new int[]{key}, occurrence.accessors(), occurrence.policy(), occurrence.weights()
		);
	}

	/** Packs the published decimals and lanes into the same representation used for ordering. */
	private static long pack(@Nonnull TextRank text) {
		final TextQuality quality = text.quality();
		return (long) quality.wordsMatched() << 56 | (long) (255 - quality.typoDistance()) << 48 |
			(long) (255 - quality.inexactWords()) << 40 | fixed(text.strength().total()) << 24;
	}

	/** Converts exact published points back to the scorer's fixed-point units. */
	private static long fixed(@Nonnull BigDecimal points) {
		return points.multiply(BigDecimal.valueOf(FulltextScoringPolicy.STRENGTH_SCALE)).longValueExact();
	}

	/** Compares word evidence to the scoring copy that supplied quality. */
	private static void assertFormulaWords(@Nonnull TextQuality quality, @Nonnull FormulaScores formula) {
		assertEquals(formula.breakdown().unitsAsked(), quality.wordsAsked());
		assertEquals(Arrays.stream(formula.breakdown().perKey()[0].words()).map(word -> word.matchClass()).toList(),
			quality.words().stream().map(WordMatch::kind).toList());
	}

	/** Compares place evidence to the scoring copy that supplied strength. */
	private static void assertFormulaPlaces(@Nonnull List<PlaceStrength> places, @Nonnull FormulaScores formula) {
		final KeyBreakdown breakdown = formula.breakdown().perKey()[0];
		final List<PlaceBreakdown> expected = Arrays.stream(breakdown.places())
			.filter(place -> place.raw() > 0 || place.units() > 0).toList();
		assertEquals(expected.size(), places.size());
		for (int i = 0; i < expected.size(); i++) {
			assertEquals(expected.get(i).raw(), places.get(i).raw());
			assertEquals(expected.get(i).units(), fixed(places.get(i).units()));
			assertEquals(expected.get(i).unitsBeforeCap() > expected.get(i).units(), places.get(i).saturated());
		}
	}

	/** Compares keys and count and, where planning steps are shared, all telemetry values except timing and ranking. */
	private static void assertParity(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session,
		@Nonnull Query without, @Nonnull Query with, boolean compareTree
	) {
		final QueryPlan baselinePlan = preparePlan(evita, session, without);
		final QueryPlan recordedPlan = preparePlan(evita, session, with);
		final EvitaResponse<EntityReference> baseline = baselinePlan.execute();
		final EvitaResponse<EntityReference> recorded = recordedPlan.execute();
		assertSameTokenPayloads(executedFilter(baselinePlan), executedFilter(recordedPlan));
		assertEquals(keys(baseline), keys(recorded), with::toString);
		assertEquals(baseline.getTotalRecordCount(), recorded.getTotalRecordCount(), with::toString);
		ranking(recorded);
		final QueryTelemetry expected = baseline.getExtraResult(QueryTelemetry.class);
		final QueryTelemetry actual = recorded.getExtraResult(QueryTelemetry.class);
		if (compareTree) {
			assertSameTree(expected, actual);
		} else {
			assertSameStep(expected, actual);
		}
	}

	/** Recursively compares the structure, arguments, exact metrics and formula plans of the two telemetry trees. */
	private static void assertSameTree(@Nonnull QueryTelemetry expected, @Nonnull QueryTelemetry actual) {
		assertSameStep(expected, actual);
		assertEquals(expected.getSteps().size(), actual.getSteps().size());
		for (int i = 0; i < expected.getSteps().size(); i++) {
			assertSameTree(expected.getSteps().get(i), actual.getSteps().get(i));
		}
	}

	/** Compares the operation, arguments, metrics and payload of a single telemetry step. */
	private static void assertSameStep(@Nonnull QueryTelemetry expected, @Nonnull QueryTelemetry actual) {
		assertEquals(expected.getOperation(), actual.getOperation());
		assertArrayEquals(expected.getArguments(), actual.getArguments(), actual.getOperation().name());
		for (final StepMetric metric : StepMetric.values()) {
			assertEquals(expected.getMetric(metric), actual.getMetric(metric), metric.name());
		}
		assertSameFormulaPlan(expected.getPlan(), actual.getPlan(), expected.getOperation() == OVERALL);
		assertEquals(expected.getTextMatching(), actual.getTextMatching());
	}

	/** Checks plan structure and costs. Executed fulltext payloads are compared separately, before links. */
	private static void assertSameFormulaPlan(
		@Nullable FormulaPlan expected, @Nullable FormulaPlan actual, boolean executed
	) {
		if (expected == null || actual == null) {
			assertEquals(expected, actual);
			return;
		}
		assertEquals(expected.id(), actual.id());
		assertEquals(expected.refTo(), actual.refTo());
		final String description = expected.description();
		if (executed && description != null && description.startsWith("FULLTEXT MATCH OF ")) {
			assertNotNull(actual.description());
			assertTrue(actual.description().startsWith("FULLTEXT MATCH OF "));
		} else {
			assertEquals(description, actual.description());
		}
		assertEquals(expected.estimatedCost(), actual.estimatedCost());
		assertEquals(expected.actualCost(), actual.actualCost());
		assertEquals(expected.resultCount(), actual.resultCount());
		assertEquals(expected.children().size(), actual.children().size());
		for (int i = 0; i < expected.children().size(); i++) {
			assertSameFormulaPlan(expected.children().get(i), actual.children().get(i), executed);
		}
	}

	/** Compares the ordered payload of every token before the formatter adds headings or links. */
	private static void assertSameTokenPayloads(@Nonnull Formula plain, @Nonnull Formula ranked) {
		assertEquals(tokenPayloads(plain), tokenPayloads(ranked));
	}

	/** Renders each fulltext formula's tokens through the plan card's own token routine, one builder per token. */
	@Nonnull
	private static List<List<String>> tokenPayloads(@Nonnull Formula formula) {
		return FormulaFinder.find(formula, FulltextFormula.class, DEEP).stream().map(fulltext -> {
			final List<StringBuilder> payloads = new ArrayList<>();
			fulltext.appendPlanTokens(token -> {
				final StringBuilder payload = new StringBuilder(64);
				payloads.add(payload);
				return payload;
			});
			return payloads.stream().map(StringBuilder::toString).toList();
		}).toList();
	}

	/** Builds one exact term per token so the formatter renders the supplied payload boundaries. */
	@Nonnull
	private static FulltextFormula captionFormula(@Nonnull String... terms) {
		final ExpandedTerm[][] tokens = Arrays.stream(terms).map(term -> new ExpandedTerm[]{
			new ExpandedTerm(0, term, new BaseBitmap(1), ImpactView.of(new byte[]{1}), 0, EXACT, 0, 1f)
		}).toArray(ExpandedTerm[][]::new);
		return new FulltextFormula(tokens, null, new FulltextScoringPolicy(Map.of(), Map.of()),
			Map.of(0, new Place(null, FulltextFieldKey.attribute("text"))), null);
	}

	/** Extracts the fulltext caption from the single-term quartz fixture's executed formula plan. */
	@Nonnull
	private static String quartzCard(@Nonnull FormulaPlan plan) {
		return plan.children().stream().map(FormulaPlan::description).filter(Objects::nonNull)
			.filter(description -> description.startsWith("FULLTEXT MATCH OF ")).findFirst().orElseThrow();
	}

	/** Searches one field over rows with varying term frequencies and a primary-key tie. */
	@Nonnull
	private static Query rankedPage(@Nonnull Require requirements) {
		return query(collection("RankedPage"), filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
			orderBy(relevanceText()), requirements);
	}

	/** Searches one source across an entity's attribute and associated data. */
	@Nonnull
	private static Query ownPlaces(@Nonnull Require requirements) {
		return query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quartz ", inAttribute("text"), inAssociatedData("text")), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), requirements);
	}

	/** Searches the same query term in two separate source slots. */
	@Nonnull
	private static Query ownSlots(@Nonnull Require requirements) {
		return query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quartz ", inAttribute("text")), textMatches("quartz ", inAssociatedData("text")),
			entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), requirements);
	}

	/** Prepares structurally equal searches in different index scopes. */
	@Nonnull
	private static Query scopedCopies(@Nonnull Require requirements) {
		final FilterConstraint text = textMatches("quartz ", inAttribute("text"));
		return query(collection("Item"), filterBy(scope(Scope.values()), entityLocaleEquals(Locale.ENGLISH),
			or(
				inScope(Scope.LIVE, text), inScope(Scope.ARCHIVED, text), entityPrimaryKeyInSet(1, 2, 3, 4, 5, 6, 7, 8)
			)),
			orderBy(relevanceText()), requirements);
	}

	/** Adds a separate own text source so the masked owner can be ranked and reach the response. */
	@Nonnull
	private static Query directReference(@Nonnull Require requirements) {
		return query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			referenceHaving("r", textMatches("quartz cobalt ", inAttribute("text"))),
			textMatches("plain ", inAttribute("text")), textMatches("quartz ", inAttribute("text")),
			entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText(referenceWeight("r", attributeWeight("text", BigDecimal.ONE)))), requirements);
	}

	/** Maps entity and group target searches back to their owners. */
	@Nonnull
	private static Query mappedReferences(@Nonnull Require requirements) {
		final FilterConstraint text = textMatches("quartz ", inAttribute("text"));
		return query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			referenceHaving("r", entityHaving(text)), referenceHaving("grouped", groupHaving(text)),
			entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), requirements);
	}

	/** Lets relevance consume the first two hits and sorts the remainder by attribute. */
	@Nonnull
	private static Query segmented(@Nonnull Require requirements) {
		return query(collection("RankedPage"), filterBy(entityLocaleEquals(Locale.ENGLISH),
			or(textMatches("quartz "), entityPrimaryKeyInSet(1, 2, 3, 4, 5))),
			orderBy(segments(
				segment(orderBy(relevanceText()), limit(2)),
				segment(orderBy(attributeNatural("code", DESC)))
			)), requirements);
	}

	/** Selects the same ranking sources on the forced prefetch plan. */
	@Nonnull
	private static Query prefetch(@Nonnull Require requirements) {
		return query(collection("Item"), filterBy(PlanPreference.PREFETCH.filter(
			LIVE_KEYS, entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")
		)), orderBy(relevanceText()), requirements);
	}
}
