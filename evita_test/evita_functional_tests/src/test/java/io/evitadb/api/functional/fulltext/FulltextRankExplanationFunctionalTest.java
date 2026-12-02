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
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CollapsedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CombinedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MappedReferenceScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MaskedReferenceScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.PlaceWeight;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.WeightOrigin;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.RelevanceTextSorter;
import io.evitadb.core.query.sort.segment.sorter.SegmentSorter;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.KeyBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.WordBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.WordPlaceBreakdown;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.index.fulltext.FulltextTermExactness;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Compares the explanation tree with each production relevance sorter's input and page slice. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@Tag(ORDER)
@DisplayName("Relevance explanations at the executed sorter")
class FulltextRankExplanationFunctionalTest implements EvitaTestSupport {
	private static final String DATASET = "fulltextRanking";
	private static final int[] LIVE_KEYS = {1, 2, 3, 4, 5, 6, 7};
	private static final int[] ALL_KEYS = {1, 2, 3, 4, 5, 6, 7, 8};

	/**
	 * Shares the place-weight and composition data and adds rows needed by this test's invocations.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@DataSet(DATASET)
	void createDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit()).updateVia(session);
			session.defineEntitySchema("SplitText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attribute -> attribute.localized().searchable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("SplitText", 1)
				.setAttribute("text", Locale.ENGLISH, "amber1234"));
			session.upsertEntity(session.createNewEntity("SplitText", 2)
				.setAttribute("text", Locale.ENGLISH, "amber 1234"));
			session.upsertEntity(session.createNewEntity("SplitText", 3)
				.setAttribute("text", Locale.ENGLISH, "plain"));
			FulltextRankingFixtures.definePlaceWeights(session, new String[]{"Base"}, LIVE_KEYS);
			FulltextRankingFixtures.definePlaceIdentity(session);
			session.upsertEntity(session.getEntity("Base", 4, entityFetchAll().getRequirements()).orElseThrow().openForWrite()
				.setReference("r", 104, row -> row.setAttribute("text", Locale.ENGLISH, "quartz cobalt")));
			session.upsertEntity(session.createNewEntity("Base", 8).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, "quartz"));
			session.getEntitySchemaOrThrow("Base").openForWrite()
				.withReferenceToEntity("grouped", "BaseBlock", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.withGroupTypeRelatedToEntity("BaseBlock"))
				.updateVia(session);
			session.upsertEntity(session.getEntity("Base", 1, entityFetchAll().getRequirements()).orElseThrow().openForWrite()
				.setAssociatedData("text", Locale.ENGLISH, "quartz")
				.setReference("grouped", 106, row -> row.setGroup("BaseBlock", 104)));
			session.upsertEntity(session.createNewEntity("PlaceTarget", 5).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, new String[]{"violetberry violetberry violetberry"}));
			session.upsertEntity(session.createNewEntity("PlaceOwner", 4)
				.setAttribute("text", Locale.ENGLISH, new String[]{"unrelated"})
				.setReference("blocks", 1).setReference("blocks", 5));
			session.upsertEntity(session.createNewEntity("PlaceOwner", 5).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, new String[]{"unrelated"}));
		});
	}

	/**
	 * One text source searches an own attribute and associated data in the same score.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains an own text source over multiple places")
	void shouldKeepOneSlotWhenOwnTextSearchesTwoPlaces(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quartz ", inAttribute("text"), inAssociatedData("text")), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final VerifiedInvocation invocation = verify(evita, query, 1).getFirst();
		final CombinedScores scores = invocation.explanation();
		assertEquals(1, scores.slots().size());
		final FormulaScores source = assertInstanceOf(FormulaScores.class, scores.slots().getFirst());
		final FulltextFormula formula = source.source();
		final List<PlaceWeight> places = formula.describePlaces(invocation.weights());
		assertEquals(2, places.size());
		assertEquals(
			Set.of(new Place(null, FulltextFieldKey.attribute("text")),
				new Place(null, FulltextFieldKey.associatedData("text"))),
			places.stream().map(PlaceWeight::place).collect(Collectors.toSet())
		);
		final int owner = 1;
		final int ownerIndex = Arrays.binarySearch(scores.keys(), owner);
		final int combinedStrength = FulltextScoringPolicy.strength(scores.composites()[ownerIndex]);
		for (final PlaceWeight place : places) {
			assertTrue(place.retained());
			// Both places of the base collection carry the schema weight 1 and the ordering overrides neither.
			assertEquals(1f, place.weight());
			assertEquals(WeightOrigin.SCHEMA, place.origin());
			final long withoutPlace = formula.getFulltextScores(new int[]{owner}, Map.of(place.place(), 0f))
				.composites()[0];
			final int otherPlaceStrength = FulltextScoringPolicy.strength(withoutPlace);
			assertTrue(otherPlaceStrength > 0);
			assertTrue(combinedStrength > otherPlaceStrength);
		}
	}

	/**
	 * Independent text searches remain separate slots even when both search the same text.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains both slots of a query with two text searches")
	void shouldKeepTwoSlotsWhenSearchesHaveDifferentSelectors(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quartz ", inAttribute("text")), textMatches("quartz ", inAssociatedData("text")),
			entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores scores = verify(evita, query, 1).getFirst().explanation();
		final int ownerIndex = Arrays.binarySearch(scores.keys(), 1);
		assertEquals(2, scores.slots().size());
		for (final FulltextScoreExplanation slot : scores.slots()) {
			assertTrue(FulltextScoringPolicy.strength(slot.composites()[ownerIndex]) > 0);
		}
		assertTrue(scores.creditedBonus()[ownerIndex] > 0);
	}

	/**
	 * An equal search prepared separately for LIVE and ARCHIVED is represented by a collapse.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Keeps the LIVE and ARCHIVED copies inside one slot")
	void shouldCollapseCopiesWhenBothScopesPrepareTheSameSearch(@Nonnull Evita evita) {
		final FilterConstraint text = textMatches("quartz ", inAttribute("text"));
		final Query query = query(collection("Base"), filterBy(scope(Scope.values()), entityLocaleEquals(Locale.ENGLISH),
			or(inScope(Scope.LIVE, text), inScope(Scope.ARCHIVED, text), entityPrimaryKeyInSet(ALL_KEYS))),
			orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores result = verify(evita, query, 1, 8).getFirst().explanation();
		final CollapsedScores copies = assertInstanceOf(CollapsedScores.class, result.slots().getFirst());
		assertEquals(2, copies.copies().size());
		for (final FulltextScoreExplanation copy : copies.copies()) {
			assertInstanceOf(FormulaScores.class, copy);
		}
		final int live = Arrays.binarySearch(copies.keys(), 1);
		final int archived = Arrays.binarySearch(copies.keys(), 8);
		assertTrue(copies.qualityCopy()[live] >= 0);
		assertTrue(copies.qualityCopy()[archived] >= 0);
		assertNotEquals(copies.qualityCopy()[live], copies.qualityCopy()[archived]);
	}

	/**
	 * A partially matching union can score an owner that no direct reference row admits, while an owner the union
	 * does not score is not marked.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains the unmasked union and marks the rejected owner")
	void shouldMarkOwnerWhenTheUnionScoresButNoReferenceRowMatches(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			referenceHaving("r", textMatches("quartz cobalt ", inAttribute("text"))), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText(referenceWeight("r", attributeWeight("text", BigDecimal.ONE)))),
			require(page(1, 1)));
		final VerifiedInvocation invocation = verify(evita, query, 1, 3).getFirst();
		final MaskedReferenceScores direct = assertInstanceOf(
			MaskedReferenceScores.class, invocation.explanation().slots().getFirst()
		);
		final int masked = Arrays.binarySearch(direct.keys(), 3);
		assertTrue(direct.maskedOut()[masked]);
		assertNotEquals(0, direct.union().composites()[masked]);
		assertEquals(0, direct.composites()[masked]);
		final int admitted = Arrays.binarySearch(direct.keys(), 4);
		assertFalse(direct.maskedOut()[admitted]);
		assertNotEquals(0, direct.composites()[admitted]);
		// Owner 1 holds no text in any row of the reference, so the union itself leaves it unscored.
		final int unscored = Arrays.binarySearch(direct.keys(), 1);
		assertEquals(0, direct.union().composites()[unscored]);
		assertFalse(direct.maskedOut()[unscored]);
		assertEquals(0, direct.composites()[unscored]);
		final FormulaScores union = assertInstanceOf(FormulaScores.class, direct.union());
		assertEquals(WeightOrigin.QUERY, union.source().describePlaces(invocation.weights()).getFirst().origin());
		assertEquals(1, union.breakdown().perKey()[masked].matchedUnits());
		assertEquals(2, union.breakdown().perKey()[admitted].matchedUnits());
		final WordPlaceBreakdown cobalt = union.breakdown().perKey()[admitted].words()[1].places()[0];
		assertEquals("cobalt", union.source().getTokens()[1][cobalt.winner()].term());
	}

	/**
	 * Entity and group mappings carry the scored target strengths to different owners.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains entityHaving and groupHaving as separate mapped slots")
	void shouldKeepMappedSlotsWhenEntitiesAndGroupsSupplyScores(@Nonnull Evita evita) {
		final FilterConstraint target = textMatches("quartz ", inAttribute("text"));
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			referenceHaving("r", entityHaving(target)), referenceHaving("grouped", groupHaving(target)),
			entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores result = verify(evita, query, 1, 4).getFirst().explanation();
		assertEquals(2, result.slots().size());
		for (final int owner : new int[]{1, 4}) {
			final int index = Arrays.binarySearch(result.keys(), owner);
			int scored = 0;
			for (final FulltextScoreExplanation slot : result.slots()) {
				final MappedReferenceScores mapped = assertInstanceOf(MappedReferenceScores.class, slot);
				if (mapped.composites()[index] != 0) {
					scored++;
					assertEquals((mapped.strengthBeforeFactor()[index] + 1) / 2,
						FulltextScoringPolicy.strength(mapped.composites()[index]));
				}
			}
			assertEquals(1, scored);
		}
	}

	/**
	 * Both segment invocations score their own input, and the second cannot see keys placed by the first.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains both scoped segments after their predicates and earlier consumption")
	void shouldExcludeDrainedKeysWhenTheSecondTextSegmentRuns(@Nonnull Evita evita) {
		final FilterConstraint predicate = textMatches("quartz ");
		final Query query = query(collection("Base"), filterBy(scope(Scope.values()), entityLocaleEquals(Locale.ENGLISH)),
			orderBy(inScope(Scope.LIVE, segments(
				segment(entityHaving(predicate),
					orderBy(relevanceText(associatedDataWeight("text", BigDecimal.valueOf(3)))), limit(1)),
				segment(entityHaving(predicate), orderBy(relevanceText()))
			))), require(page(1, 2)));
		final List<VerifiedInvocation> invocations = verify(evita, query);
		assertEquals(2, invocations.size());
		final VerifiedInvocation first = invocations.getFirst();
		final VerifiedInvocation second = invocations.getLast();
		assertArrayEquals(LIVE_KEYS, first.input());
		assertArrayEquals(Arrays.stream(first.input()).filter(key -> key != first.written()[0]).toArray(),
			second.input());
	}

	/**
	 * The relevance sorter itself restricts input for an inScope ordering.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains only the records admitted by the ordering scope after the earlier sorter")
	void shouldExcludeArchivedAndPlacedKeysWhenOrderingOnlyLiveRecords(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(scope(Scope.values()), entityLocaleEquals(Locale.ENGLISH),
			textMatches("quartz ")), orderBy(entityPrimaryKeyExact(2), inScope(Scope.LIVE, relevanceText())),
			require(page(1, 2)));
		assertArrayEquals(new int[]{1, 3, 4, 5, 6, 7}, verify(evita, query).getFirst().input());
	}

	/**
	 * Telemetry verifies execution took the requested prefetch path.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains the relevance ordering of a query proven to prefetch")
	void shouldScoreTheSameWhenThePrefetchPlanRuns(@Nonnull Evita evita) {
		final PlanPreference preference = PlanPreference.PREFETCH;
		final Query query = query(collection("Base"), filterBy(preference.filter(LIVE_KEYS,
			entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")
		)), orderBy(relevanceText()), require(page(1, 1), queryTelemetry(), preference.debug()));
		execute(evita, query, preference);
	}

	/**
	 * A composed override, a schema-equal override and a zero override apply to actual formula expansions.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Reports the ordering's composed, schema-equal and zero weights")
	void shouldDescribeQueryWeightsWhenTheOrderingOverridesDifferentPlaces(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
			orderBy(relevanceText(attributeWeight("text", BigDecimal.ONE),
				associatedDataWeight("text", BigDecimal.ZERO),
				referenceWeight("r", entityWeight(attributeWeight("text", BigDecimal.valueOf(3)))))),
			require(page(1, 1)));
		final VerifiedInvocation invocation = verify(evita, query).getFirst();
		final FormulaScores leaf = assertInstanceOf(FormulaScores.class, invocation.explanation().slots().getFirst());
		final FulltextFormula formula = leaf.source();
		final List<PlaceWeight> weights = formula.describePlaces(invocation.weights());
		assertWeight(weights, new Place(null, FulltextFieldKey.attribute("text")), 1f);
		assertWeight(weights, new Place(null, FulltextFieldKey.associatedData("text")), 0f);
		assertWeight(weights, new Place("r", FulltextFieldKey.attribute("text")), 3f);
		// The breakdown's place rows carry the weights the scorer used; they align with the described retained places.
		final List<PlaceWeight> retained = weights.stream().filter(PlaceWeight::retained).toList();
		assertEquals(retained.size(), leaf.places().length);
		for (int p = 0; p < leaf.places().length; p++) {
			assertEquals(retained.get(p).place(), leaf.places()[p]);
			assertEquals(retained.get(p).weight(), leaf.breakdown().placeWeights()[p]);
		}
	}

	/** Lifted target places retain their formula identity and sort before ordinary places. */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Links a winning term to its lifted composition place in signed id order")
	void shouldLinkLiftedPlacesWhenCompositionSuppliesAHit(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quartz "), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores explanation = verify(evita, query, 5).getFirst().explanation();
		final FormulaScores leaf = assertInstanceOf(FormulaScores.class, explanation.slots().getFirst());
		final int[] ids = leaf.breakdown().placeIds();
		assertTrue(ids[0] < 0);
		assertTrue(ids[ids.length - 1] > 0);
		for (int p = 1; p < ids.length; p++) {
			assertTrue(ids[p - 1] < ids[p]);
		}
		final int key = Arrays.binarySearch(leaf.keys(), 5);
		final WordBreakdown word = leaf.breakdown().perKey()[key].words()[0];
		assertEquals(1, word.places().length);
		final WordPlaceBreakdown hit = word.places()[0];
		assertTrue(ids[hit.place()] < 0);
		assertEquals(new Place("r", FulltextFieldKey.associatedData("text")), leaf.places()[hit.place()]);
		assertEquals("quartz", leaf.source().getTokens()[0][hit.winner()].term());
	}

	/** An unfinished fragment can hit a dictionary term with no typo and without being exact. */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Reports a prefix hit for an unfinished last word")
	void shouldReportPrefixWhenTheLastWordIsUnfinished(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quar", inAttribute("text")), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores explanation = verify(evita, query, 1).getFirst().explanation();
		final FormulaScores leaf = assertInstanceOf(FormulaScores.class, explanation.slots().getFirst());
		final WordBreakdown word = leaf.breakdown().perKey()[Arrays.binarySearch(leaf.keys(), 1)].words()[0];
		assertEquals(FulltextTermExactness.PREFIX, word.matchClass());
		assertEquals(0, word.distance());
		assertFalse(word.exact());
		assertEquals("quartz", leaf.source().getTokens()[0][word.places()[0].winner()].term());
	}

	/** The fuzzy class and best edit distance reach the rank explanation. */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Reports a fuzzy hit and distance one for a typo")
	void shouldReportFuzzyDistanceWhenATypoMatches(@Nonnull Evita evita) {
		final Query query = query(collection("Base"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("quarzz ", inAttribute("text")), entityPrimaryKeyInSet(LIVE_KEYS)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores explanation = verify(evita, query, 1).getFirst().explanation();
		final FormulaScores leaf = assertInstanceOf(FormulaScores.class, explanation.slots().getFirst());
		final WordBreakdown word = leaf.breakdown().perKey()[Arrays.binarySearch(leaf.keys(), 1)].words()[0];
		assertEquals(FulltextTermExactness.FUZZY, word.matchClass());
		assertEquals(1, word.distance());
		assertFalse(word.exact());
		assertEquals("quartz", leaf.source().getTokens()[0][word.places()[0].winner()].term());
	}

	/** A configured language splits a query word that can score through separate terms in the document. */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Reports the two covered parts of a word-number split")
	void shouldReportPartCoverageWhenTheLanguageSplitsAWord(@Nonnull Evita evita) {
		final Query query = query(collection("SplitText"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(
			textMatches("amber1234 ", inAttribute("text")), entityPrimaryKeyInSet(1, 2, 3)
		)), orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores explanation = verify(evita, query, 1, 2).getFirst().explanation();
		final FormulaScores leaf = assertInstanceOf(FormulaScores.class, explanation.slots().getFirst());
		assertEquals(2, leaf.breakdown().unitsAsked());
		final KeyBreakdown key = leaf.breakdown().perKey()[Arrays.binarySearch(leaf.keys(), 2)];
		assertEquals(1, key.words().length);
		final WordBreakdown word = key.words()[0];
		assertEquals(2, word.units());
		assertEquals(FulltextTermExactness.EXACT, word.matchClass());
		assertEquals(0, word.distance());
		final List<String> terms = Arrays.stream(word.places()[0].hitExpansions())
			.mapToObj(index -> leaf.source().getTokens()[0][index].term()).toList();
		assertTrue(terms.containsAll(List.of("amber", "1234")));
		assertFalse(terms.contains("amber1234"));
	}

	/**
	 * One owner can receive two target-scope copies with different winning quality and strength lanes.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@Test
	@UseDataSet(DATASET)
	@DisplayName("Explains distinct mapped quality and strength winners from target scopes")
	void shouldKeepDifferentWinnersWhenAnOwnerReferencesTargetsInTwoScopes(@Nonnull Evita evita) {
		final Query query = query(collection("PlaceOwner"), filterBy(scope(Scope.values()),
			entityLocaleEquals(Locale.ENGLISH), or(entityPrimaryKeyInSet(1, 2, 3, 4, 5), referenceHaving("blocks",
				entityHaving(textMatches("violet", inAttribute("text")))))),
			orderBy(relevanceText()), require(page(1, 1)));
		final CombinedScores result = verify(evita, query, 4).getFirst().explanation();
		final CollapsedScores copies = assertInstanceOf(CollapsedScores.class, result.slots().getFirst());
		final int owner = Arrays.binarySearch(copies.keys(), 4);
		assertTrue(copies.qualityCopy()[owner] >= 0);
		assertTrue(copies.strengthCopy()[owner] >= 0);
		assertNotEquals(copies.qualityCopy()[owner], copies.strengthCopy()[owner]);
		final MappedReferenceScores qualityWinner = assertInstanceOf(
			MappedReferenceScores.class, copies.copies().get(copies.qualityCopy()[owner])
		);
		final MappedReferenceScores strengthWinner = assertInstanceOf(
			MappedReferenceScores.class, copies.copies().get(copies.strengthCopy()[owner])
		);
		assertTrue(qualityWinner.strengthBeforeFactor()[owner] > 0);
		assertTrue(strengthWinner.strengthBeforeFactor()[owner] > qualityWinner.strengthBeforeFactor()[owner]);
	}

	/**
	 * Executes and verifies without a steering preference.
	 *
	 * @param evita engine holding the shared dataset
	 * @param query the request to plan and execute
	 * @param included additional keys to verify
	 * @return the verified relevance invocations in execution order
	 */
	@Nonnull
	private static List<VerifiedInvocation> verify(@Nonnull Evita evita, @Nonnull Query query, @Nonnull int... included) {
		return execute(evita, query, null, included);
	}

	/**
	 * Installs a probe at every relevance sorter before executing the production plan once.
	 *
	 * @param evita engine holding the shared dataset
	 * @param query the request to plan and execute
	 * @param preference expected plan preference, or null without an assertion
	 * @param included additional keys to verify
	 * @return the verified relevance invocations in execution order
	 */
	@Nonnull
	private static List<VerifiedInvocation> execute(
		@Nonnull Evita evita, @Nonnull Query query, @Nullable PlanPreference preference, @Nonnull int... included
	) {
		final List<SortInvocation> invocations = new ArrayList<>();
		final List<VerifiedInvocation> verified = new ArrayList<>();
		evita.queryCatalog(TEST_CATALOG, session -> {
			final QueryPlan plan = QueryPlanner.planQuery(context(evita, session, query));
			writeField(QueryPlan.class, plan, "sorters", substitute(plan.getSorters(), invocations));
			final EvitaResponse<EntityReference> response = plan.execute();
			if (preference != null) {
				preference.assertTaken(response);
			}
			assertFalse(invocations.isEmpty(), "The plan must execute a relevance sorter");
			for (final SortInvocation invocation : invocations) {
				verified.add(invocation.verify(response, included));
			}
		});
		return verified;
	}

	/**
	 * Builds the same engine planning context as the other fulltext functional tests.
	 *
	 * @param evita engine holding the shared dataset
	 * @param session the active query session
	 * @param query the request to plan
	 * @return the planning context for the request
	 */
	@Nonnull
	private static QueryPlanningContext context(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final EntityCollection collection = (EntityCollection) catalog.getCollectionForEntityOrThrowException(
			query.getCollection().getEntityType());
		final EvitaSessionContract actual = Proxy.isProxyClass(session.getClass()) ?
			readField(Proxy.getInvocationHandler(session).getClass(), Proxy.getInvocationHandler(session),
				"evitaSession") : session;
		return new QueryPlanningContext(catalog, collection, actual,
			new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null),
			QueryTelemetry.root(QueryPhase.OVERALL), readField(EntityCollection.class, collection, "indexes"),
			readField(EntityCollection.class, collection, "indexesByPrimaryKey"), NoCacheSupervisor.INSTANCE);
	}

	/**
	 * Replaces relevance sorters in an ordered chain, descending through wrappers.
	 *
	 * @param sorters the chain of sorters to instrument
	 * @param invocations destination for invocations in execution order
	 * @return the chain with relevance sorters instrumented
	 */
	@Nonnull
	private static List<Sorter> substitute(
		@Nonnull Collection<Sorter> sorters, @Nonnull List<SortInvocation> invocations
	) {
		return sorters.stream().map(sorter -> substitute(sorter, invocations)).toList();
	}

	/**
	 * Retains the production segment and scope wrappers around the instrumented sorter.
	 *
	 * @param sorter the sorter to instrument
	 * @param invocations destination for invocations in execution order
	 * @return the original sorter or its relevance probe
	 */
	@Nonnull
	private static Sorter substitute(@Nonnull Sorter sorter, @Nonnull List<SortInvocation> invocations) {
		if (sorter instanceof RelevanceTextSorter relevance) {
			return new RecordingRelevanceSorter(relevance, invocations);
		}
		if (sorter instanceof SegmentSorter segment) {
			final List<Sorter> embedded = readField(SegmentSorter.class, segment, "embeddedSorters");
			writeField(SegmentSorter.class, segment, "embeddedSorters", substitute(embedded, invocations));
		} else if (sorter instanceof ScopedSorter scoped) {
			final Sorter delegate = readField(ScopedSorter.class, scoped, "delegate");
			writeField(ScopedSorter.class, scoped, "delegate", substitute(delegate, invocations));
		}
		return sorter;
	}

	/**
	 * Looks up a field of a known planner or sorter class.
	 *
	 * @param type the class declaring the field
	 * @param name the field name
	 * @return the accessible field
	 * @throws ReflectiveOperationException when the field is unavailable
	 */
	@Nonnull
	private static Field field(@Nonnull Class<?> type, @Nonnull String name) throws ReflectiveOperationException {
		final Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	/**
	 * Reads fields using the declaring type so subclasses do not change lookup behavior.
	 *
	 * @param type the class declaring the field
	 * @param owner the field receiver
	 * @param name the field name
	 * @param <T> the expected field type
	 * @return the field value
	 */
	@Nullable
	@SuppressWarnings("unchecked")
	private static <T> T readField(@Nonnull Class<?> type, @Nonnull Object owner, @Nonnull String name) {
		try {
			return (T) field(type, name).get(owner);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}

	/**
	 * Replaces a test plan's sorter chain or a wrapper's nested sorter.
	 *
	 * @param type the class declaring the field
	 * @param owner the field receiver
	 * @param name the field name
	 * @param value replacement for the existing value
	 */
	private static void writeField(
		@Nonnull Class<?> type, @Nonnull Object owner, @Nonnull String name, @Nonnull Object value
	) {
		try {
			field(type, name).set(owner, value);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}

	/**
	 * Checks that a retained place reports the exact override consumed for this ordering.
	 *
	 * @param weights the reported places
	 * @param place the place with an override
	 * @param weight expected override
	 */
	private static void assertWeight(@Nonnull List<PlaceWeight> weights, @Nonnull Place place, float weight) {
		final PlaceWeight described = weights.stream().filter(it -> place.equals(it.place())).findFirst().orElseThrow();
		assertTrue(described.retained());
		assertEquals(weight, described.weight());
		assertEquals(WeightOrigin.QUERY, described.origin());
	}

	/** Captures the keys and slice used by the unmodified relevance sorting implementation. */
	private static final class RecordingRelevanceSorter extends RelevanceTextSorter {
		/** Actual slots of the executed ordering. */
		@Nonnull private final FulltextScoreAccessor[] accessors;
		/** Scope indexes used by the ordering, or null for an unrestricted invocation. */
		@Nullable private final EntityIndex[] scopeIndexes;
		/** Coefficient and schema defaults used by the ordering. */
		@Nonnull private final FulltextScoringPolicy policy;
		/** Actual override map of the ordering. */
		@Nonnull private final Map<Place, Float> weights;
		/** Invocations in the order they executed. */
		@Nonnull private final List<SortInvocation> invocations;

		/**
		 * Copies the planned sorter's inputs and shares a record of invocation order.
		 *
		 * @param original the planned relevance sorter
		 * @param invocations destination for invocations in execution order
		 */
		private RecordingRelevanceSorter(
			@Nonnull RelevanceTextSorter original, @Nonnull List<SortInvocation> invocations
		) {
			this(readField(RelevanceTextSorter.class, original, "accessors"),
				readField(RelevanceTextSorter.class, original, "scopeIndexes"),
				readField(RelevanceTextSorter.class, original, "scoringPolicy"),
				readField(RelevanceTextSorter.class, original, "weights"), invocations);
		}

		/**
		 * Initializes both the normal sorter and its test probe with the ordering's configuration.
		 *
		 * @param accessors the planned scoring slots
		 * @param scopeIndexes indexes of the ranked scopes, or null for all scopes
		 * @param policy the planned scoring policy
		 * @param weights the ordering overrides
		 * @param invocations destination for invocations in execution order
		 */
		private RecordingRelevanceSorter(
			@Nonnull FulltextScoreAccessor[] accessors, @Nullable EntityIndex[] scopeIndexes,
			@Nonnull FulltextScoringPolicy policy, @Nonnull Map<Place, Float> weights,
			@Nonnull List<SortInvocation> invocations
		) {
			super(accessors, scopeIndexes, policy, weights);
			this.accessors = accessors;
			this.scopeIndexes = scopeIndexes;
			this.policy = policy;
			this.weights = weights;
			this.invocations = invocations;
		}

		/**
		 * Captures input after any outer wrapper and applies the relevance sorter's own scope restriction.
		 *
		 * @param context the invocation context
		 * @param result the array receiving the ranked slice
		 * @param skippedRecordsConsumer callback for skipped keys, if present
		 * @return the context after ranking
		 */
		@Nonnull
		@Override
		public SortingContext sortAndSlice(
			@Nonnull SortingContext context, @Nonnull int[] result, @Nullable IntConsumer skippedRecordsConsumer
		) {
			final int[] input = Arrays.stream(context.nonSortedKeys().getArray()).filter(this::inScope).toArray();
			final SortingContext after = super.sortAndSlice(context, result, skippedRecordsConsumer);
			if (input.length > 0 && context.recomputedEndIndex() > 0) {
				this.invocations.add(new SortInvocation(this, input, context.recomputedStartIndex(),
					context.recomputedEndIndex(), context.peak(), Arrays.copyOfRange(result, context.peak(), after.peak())));
			}
			return after;
		}

		/**
		 * Tests membership in the union of the planned ordering's scope indexes.
		 *
		 * @param key the candidate key
		 * @return whether this ordering admits the key
		 */
		private boolean inScope(int key) {
			return this.scopeIndexes == null ||
				Arrays.stream(this.scopeIndexes).anyMatch(index -> index.getAllPrimaryKeys().contains(key));
		}
	}

	/**
	 * Retains the independent oracle inputs and output slice of one relevance invocation.
	 *
	 * @param probe the executed sorter with the planned scoring inputs
	 * @param input sorted keys after the scope restriction
	 * @param start start of the requested slice within the ranked keys
	 * @param end end of the requested slice within the ranked keys
	 * @param offset index where this invocation starts writing its slice
	 * @param written keys this invocation placed
	 */
	private record SortInvocation(
		@Nonnull RecordingRelevanceSorter probe, @Nonnull int[] input, int start, int end, int offset,
		@Nonnull int[] written
	) {
		/**
		 * Returns an explanation including the requested keys and two additional off-page candidates.
		 *
		 * @param included additional keys to explain
		 * @return the explanation for the selected subset
		 */
		@Nonnull
		private CombinedScores explain(@Nonnull int... included) {
			final int[] offPage = Arrays.stream(this.input)
				.filter(key -> Arrays.stream(this.written).noneMatch(writtenKey -> key == writtenKey))
				.limit(2).toArray();
			assertEquals(2, offPage.length, "Each invocation needs at least two off-page inputs");
			final int[] keys = IntStream.concat(Arrays.stream(included),
				IntStream.concat(Arrays.stream(this.written), Arrays.stream(offPage))).sorted().distinct().toArray();
			return FulltextScoreCombiner.explain(keys, this.probe.accessors, this.probe.policy, this.probe.weights);
		}

		/**
		 * Compares subset scores and the written page slice with a fresh scoring run over the recorded input.
		 *
		 * @param response the response written by the probed query
		 * @param included additional keys to verify
		 * @return the evidence after verification
		 */
		@Nonnull
		private VerifiedInvocation verify(@Nonnull EvitaResponse<EntityReference> response, @Nonnull int... included) {
			final Result oracle = FulltextScoreCombiner.combine(
				this.input, this.probe.accessors, this.probe.policy, this.probe.weights);
			final int[] top = FulltextPhaseOneScorer.selectTopN(
				this.input, oracle.composites(), this.end, oracle.postingsWalked()).primaryKeys();
			assertArrayEquals(Arrays.copyOfRange(top, Math.min(this.start, top.length), top.length), this.written);
			assertArrayEquals(this.written, response.getRecordData().stream().skip(this.offset).limit(this.written.length)
				.mapToInt(EntityReference::getPrimaryKey).toArray());
			final CombinedScores explanation = explain(included);
			assertSubset(explanation, oracle);
			assertInternallyConsistent(explanation, this.probe.policy);
			for (int i = 0; i < this.probe.accessors.length; i++) {
				final FulltextScoreExplanation slot = explanation.slots().get(i);
				assertSame(explanation.keys(), slot.keys());
				assertSubset(slot, this.probe.accessors[i].getFulltextScores(this.input, this.probe.weights));
				assertFormulaBreakdowns(slot, this.input, this.probe.weights);
			}
			return new VerifiedInvocation(this.input, this.written, this.probe.weights, explanation);
		}
	}

	/**
	 * Keeps the verified evidence for case-specific assertions after the query session has closed.
	 *
	 * @param input the candidate keys actually passed to ranking
	 * @param written the page slice written by ranking
	 * @param weights the override map of the ordering
	 * @param explanation the verified subset explanation
	 */
	private record VerifiedInvocation(
		@Nonnull int[] input, @Nonnull int[] written, @Nonnull Map<Place, Float> weights,
		@Nonnull CombinedScores explanation
	) { }

	/**
	 * Verifies each formula leaf, even inside a collapsed copy or a masked reference union.
	 *
	 * @param node explanation from one executed ordering slot
	 * @param input the candidate keys actually passed to ranking
	 * @param weights the override map of the ordering
	 */
	private static void assertFormulaBreakdowns(
		@Nonnull FulltextScoreExplanation node, @Nonnull int[] input, @Nonnull Map<Place, Float> weights
	) {
		switch (node) {
			case FormulaScores leaf -> {
				assertSame(leaf.keys(), leaf.breakdown().keys());
				assertArrayEquals(leaf.composites(),
					Arrays.stream(leaf.breakdown().perKey()).mapToLong(KeyBreakdown::composite).toArray());
				assertSubset(leaf, leaf.source().getFulltextScores(input, weights));
			}
			case CollapsedScores copies -> {
				for (final FulltextScoreExplanation copy : copies.copies()) {
					assertFormulaBreakdowns(copy, input, weights);
				}
			}
			case MaskedReferenceScores masked -> {
				final FormulaScores union = assertInstanceOf(FormulaScores.class, masked.union());
				assertSame(masked.keys(), union.keys());
				assertFormulaBreakdowns(union, input, weights);
			}
			case CombinedScores combined -> {
				for (final FulltextScoreExplanation slot : combined.slots()) {
					assertFormulaBreakdowns(slot, input, weights);
				}
			}
			case MappedReferenceScores ignored -> { }
			case FulltextScoreExplanation.SourceScores unexpected ->
				fail("The executed sorter should expose formula or mapped-reference evidence for this source");
		}
	}

	/**
	 * Re-derives each fold's winners and operands from its children's composites, so the evidence a ranking record
	 * displays reproduces the composite the sorter placed on every route.
	 *
	 * @param node explanation of one executed ordering or one of its descendants
	 * @param policy the scoring policy of the executed ordering
	 */
	private static void assertInternallyConsistent(
		@Nonnull FulltextScoreExplanation node, @Nonnull FulltextScoringPolicy policy
	) {
		switch (node) {
			case CombinedScores combined -> {
				for (int i = 0; i < combined.keys().length; i++) {
					assertSlotFold(combined, i, policy);
				}
				for (final FulltextScoreExplanation slot : combined.slots()) {
					assertInternallyConsistent(slot, policy);
				}
			}
			case CollapsedScores copies -> {
				for (int i = 0; i < copies.keys().length; i++) {
					assertCopyFold(copies, i);
				}
				for (final FulltextScoreExplanation copy : copies.copies()) {
					assertInternallyConsistent(copy, policy);
				}
			}
			case MaskedReferenceScores masked -> {
				for (int i = 0; i < masked.keys().length; i++) {
					final long union = masked.union().composites()[i];
					if (masked.maskedOut()[i]) {
						assertNotEquals(0, union);
						assertEquals(0, masked.composites()[i]);
					} else {
						assertEquals(union, masked.composites()[i]);
					}
				}
				assertInternallyConsistent(masked.union(), policy);
			}
			case MappedReferenceScores mapped -> {
				for (int i = 0; i < mapped.keys().length; i++) {
					// Math.round rounds an exact half upward, as the engine's reference weighting does.
					assertEquals(
						Math.round(mapped.strengthBeforeFactor()[i] * FulltextScoringPolicy.REFERENCE_TARGET_FACTOR),
						FulltextScoringPolicy.strength(mapped.composites()[i])
					);
				}
			}
			case FormulaScores ignored -> { }
			case FulltextScoreExplanation.SourceScores ignored -> { }
		}
	}

	/**
	 * Recomputes one key's slot winners, strength operands and bonus from the slot composites alone.
	 *
	 * @param combined the explained ordering
	 * @param i index of the key within the explained keys
	 * @param policy the scoring policy of the executed ordering
	 */
	private static void assertSlotFold(@Nonnull CombinedScores combined, int i, @Nonnull FulltextScoringPolicy policy) {
		long quality = 0;
		int qualitySlot = -1;
		int best = 0;
		int strengthSlot = -1;
		long sum = 0;
		for (int slot = 0; slot < combined.slots().size(); slot++) {
			final long composite = combined.slots().get(slot).composites()[i];
			// The first slot with the best unsigned quality owns the quality lanes.
			final long slotQuality = composite & FulltextScoringPolicy.QUALITY_MASK;
			if (Long.compareUnsigned(slotQuality, quality) > 0) {
				quality = slotQuality;
				qualitySlot = slot;
			}
			// The first scoring slot with the largest strength owns the best strength.
			final int strength = FulltextScoringPolicy.strength(composite);
			if (composite != 0 && (strengthSlot == -1 || strength > best)) {
				best = strength;
				strengthSlot = slot;
			}
			sum += strength;
		}
		final long composite = combined.composites()[i];
		assertEquals(qualitySlot, combined.qualitySlot()[i]);
		assertEquals(quality, composite & FulltextScoringPolicy.QUALITY_MASK);
		if (quality == 0) {
			assertEquals(0, composite);
			assertEquals(-1, combined.strengthSlot()[i]);
			assertEquals(0, combined.bestStrength()[i]);
			assertEquals(0, combined.strengthSum()[i]);
			return;
		}
		final long requested = policy.bonus(sum - best);
		final int strength = (int) Math.min(FulltextScoringPolicy.MAX_STRENGTH, best + requested);
		assertEquals(strengthSlot, combined.strengthSlot()[i]);
		assertEquals(best, combined.bestStrength()[i]);
		assertEquals(sum, combined.strengthSum()[i]);
		assertEquals(requested, combined.requestedBonus()[i]);
		assertEquals(strength, FulltextScoringPolicy.strength(composite));
		assertEquals(strength - best, combined.creditedBonus()[i]);
	}

	/**
	 * Recomputes one key's copy winners and collapsed composite from the copy composites alone.
	 *
	 * @param copies the explained collapse
	 * @param i index of the key within the explained keys
	 */
	private static void assertCopyFold(@Nonnull CollapsedScores copies, int i) {
		long quality = 0;
		int qualityCopy = -1;
		int strength = 0;
		int strengthCopy = -1;
		for (int copy = 0; copy < copies.copies().size(); copy++) {
			final long composite = copies.copies().get(copy).composites()[i];
			if (composite == 0) {
				continue;
			}
			// Among scoring copies, the first with the best quality and the first with the largest strength win.
			final long copyQuality = composite & FulltextScoringPolicy.QUALITY_MASK;
			if (qualityCopy == -1 || Long.compareUnsigned(copyQuality, quality) > 0) {
				quality = copyQuality;
				qualityCopy = copy;
			}
			final int copyStrength = FulltextScoringPolicy.strength(composite);
			if (strengthCopy == -1 || copyStrength > strength) {
				strength = copyStrength;
				strengthCopy = copy;
			}
		}
		assertEquals(qualityCopy, copies.qualityCopy()[i]);
		assertEquals(strengthCopy, copies.strengthCopy()[i]);
		final long expected = qualityCopy == -1
			? 0 : quality | ((long) strength << FulltextScoringPolicy.STRENGTH_SHIFT);
		assertEquals(expected, copies.composites()[i]);
	}

	/**
	 * Compares all explained keys with their corresponding composites in the full-input run.
	 *
	 * @param explanation the node explaining a subset of the input
	 * @param oracle scores over the full input
	 */
	private static void assertSubset(@Nonnull FulltextScoreExplanation explanation, @Nonnull Result oracle) {
		for (int i = 0; i < explanation.keys().length; i++) {
			final int index = Arrays.binarySearch(oracle.primaryKeys(), explanation.keys()[i]);
			assertTrue(index >= 0, "Explained key must belong to this invocation's input");
			assertEquals(oracle.composites()[index], explanation.composites()[i]);
		}
	}
}
