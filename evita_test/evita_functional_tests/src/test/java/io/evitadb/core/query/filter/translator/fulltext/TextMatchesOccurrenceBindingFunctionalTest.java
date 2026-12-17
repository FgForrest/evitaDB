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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryConstraints;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.ReferenceHaving;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TextSearch;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanBuilder;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.QueryPlanningTestSupport;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.entity.EntityPrimaryKeyRangeFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.ReferenceFulltextFormula;
import io.evitadb.core.query.algebra.reference.ReferencedOwnerExistenceFormula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FormulaOptimizer;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScopeBinding;
import io.evitadb.core.query.indexSelection.IndexSelectionVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.algebra.prefetch.PrefetchFormulaVisitor;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.require.QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.MATCHES_NOTHING;
import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome.PREPARED;
import static io.evitadb.core.query.QueryPlanningTestSupport.*;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.TEXT_MATCHING;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises occurrence collection with real indexes, visitors, memoization and plan publication. */
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Text occurrence binding and plan publication")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FILTER)
@Tag(FULLTEXT)
class TextMatchesOccurrenceBindingFunctionalTest {
	private static final String CATALOG = "testCatalog";
	private static final String DATA = "occurrenceBindings";
	private static final String EMPTY_GROUP = "EmptyTargetGroup";
	private static final TextMatchesOccurrenceDemand ACTIVE = TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS);

	/** Creates the shared searchable dataset. */
	@DataSet(DATA)
	void createDataSet(@Nonnull Evita evita) {
		QueryPlanningTestSupport.createDataSet(evita, CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(EMPTY_GROUP).withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.updateVia(session);
			session.defineEntitySchema("RankedOwner").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("label", String.class, attr -> attr.localized())
				.withReferenceToEntity("targets", TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
				.withReferenceToEntity("emptyGroups", TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().withGroupTypeRelatedToEntity(EMPTY_GROUP)
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("RankedOwner", 1)
				.setAttribute("label", Locale.ENGLISH, "first").setReference("targets", 1)
				.setReference("emptyGroups", 1));
		});
	}

	/** Captures the requested scopes before the filter post-processor combines them. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds own text in the effective scopes of inScope")
	void shouldBindPerScopeWhenOwnTextIsUnderInScope(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(scope(LIVE, ARCHIVED),
				inScope(LIVE, textMatches("amber ")), inScope(ARCHIVED, textMatches("green ")));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertInstanceOf(FulltextFormula.class, prepared(snapshot, 0, LIVE));
			assertInstanceOf(FulltextFormula.class, prepared(snapshot, 1, ARCHIVED));
		});
	}

	/** Checks that distinct leaves in the same scope publish their own membership preparations. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Preserves formula provenance for distinct own text slots")
	void shouldBindEachPreparationWhenOwnLeavesHaveDistinctMembership(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(or(textMatches("onyx "), textMatches("jade ")));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertArrayEquals(new int[]{1, 0}, snapshot.occurrences().get(0).positions());
			assertArrayEquals(new int[]{1, 1}, snapshot.occurrences().get(1).positions());
			assertArrayEquals(new int[]{1}, prepared(snapshot, 0, LIVE).compute().getArray());
			assertArrayEquals(new int[]{2}, prepared(snapshot, 1, LIVE).compute().getArray());
		});
	}

	/** Tracks the original children under synthetic conjunction and filter wrappers. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds every text child of a multi-child reference body")
	void shouldBindEveryChildWhenReferenceBodyHasSeveralChildren(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatchesOccurrences snapshot = plan(evita, session, search(referenceHaving(
				LABELS, textMatches("amber "), textMatches("onyx ")
			))).getTextMatchesOccurrences();
			assertEquals(2, snapshot.occurrences().size());
			assertArrayEquals(new int[]{1, 0}, snapshot.occurrences().get(0).positions());
			assertArrayEquals(new int[]{1, 1}, snapshot.occurrences().get(1).positions());
			assertTrue(assertInstanceOf(ReferenceFulltextFormula.class, prepared(snapshot, 0, LIVE)).matches(1, 2));
			final ReferenceFulltextFormula onyx =
				assertInstanceOf(ReferenceFulltextFormula.class, prepared(snapshot, 1, LIVE));
			assertTrue(onyx.matches(1, 1));
			assertFalse(onyx.matches(1, 2));
		});
	}

	/** A synthetic wrapper must consume both original slots of the same text instance. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds both positions of repeated text inside a synthetic reference body")
	void shouldBindBothSlotsWhenReferenceWrapperVisitsTheSameLeaf(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatches shared = textMatches("amber ");
			final Query query = search(referenceHaving(LABELS, shared, textMatches("onyx "), shared));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertEquals(3, snapshot.occurrences().size());
			assertArrayEquals(new int[]{1, 0}, snapshot.occurrences().get(0).positions());
			assertArrayEquals(new int[]{1, 2}, snapshot.occurrences().get(2).positions());
			assertSame(shared, snapshot.occurrences().get(0).constraint());
			assertSame(shared, snapshot.occurrences().get(2).constraint());
			assertSame(prepared(snapshot, 0, LIVE), prepared(snapshot, 2, LIVE));
			assertNotSame(prepared(snapshot, 0, LIVE), prepared(snapshot, 1, LIVE));
		});
	}

	/** Exercises the scoped text branch under both reduced indexes and single-owner registry rows. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Keeps scoped reference bindings on both materialized and virtual body visits")
	void shouldBindScopedTextWhenReferenceBodiesUseDifferentRepresentations(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			for (final Scope scope : List.of(LIVE, ARCHIVED)) {
				final int targetKey = scope == LIVE ? 1 : 3;
				final int ownerKey = scope == LIVE ? 1 : 4;
				final Query query = search(scope(LIVE, ARCHIVED), referenceHaving(LABELS,
					entityPrimaryKeyInSet(targetKey), inScope(scope, textMatches(scope == LIVE ? "onyx " : "opal "))
				));
				final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
				final Class<?> representation = scope == LIVE ?
					ReducedEntityIndex.class : VirtualReferencePartition.class;
				assertTrue(representation.isInstance(context.resolvePartitionsOfTargetForRead(
					context.getSchema(), context.getSchema().getReferenceOrThrowException(LABELS), scope, targetKey
				)[0]));
				final QueryPlan result = QueryPlanner.planQuery(context);
				final TextMatchesOccurrences snapshot = result.getTextMatchesOccurrences();
				assertArrayEquals(new int[]{2, 1, 0}, snapshot.occurrences().getFirst().positions());
				assertTrue(assertInstanceOf(ReferenceFulltextFormula.class, prepared(snapshot, 0, scope))
					.matches(targetKey, ownerKey));
				assertEquals(List.of(ownerKey), keys(result));
			}
		});
	}

	/** Ensures the single-owner registry path reaches the main visitor through a synthetic FilterBy. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds reference text during virtual partition evaluation")
	void shouldBindWhenBodyIsEvaluatedThroughVirtualPartitions(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(referenceHaving(SINGLE_LABELS, textMatches("amber "))), ACTIVE
			);
			assertInstanceOf(VirtualReferencePartition.class, context.resolvePartitionsOfTargetForRead(
				context.getSchema(), context.getSchema().getReferenceOrThrowException(SINGLE_LABELS), LIVE, 1
			)[0]);
			assertInstanceOf(ReferenceFulltextFormula.class,
				prepared(QueryPlanner.planQuery(context).getTextMatchesOccurrences(), 0, LIVE));
		});
	}

	/** A mixed body reaches both its materialized and virtual branches with the same preparation. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Keeps one preparation when virtual and materialized evaluations reuse it")
	void shouldBindOnceWhenBodyIsTranslatedPerPartition(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(referenceHaving(LABELS, textMatches("amber "))), ACTIVE
			);
			assertInstanceOf(ReducedEntityIndex.class, context.resolvePartitionsOfTargetForRead(
				context.getSchema(), context.getSchema().getReferenceOrThrowException(LABELS), LIVE, 1
			)[0]);
			assertInstanceOf(VirtualReferencePartition.class, context.resolvePartitionsOfTargetForRead(
				context.getSchema(), context.getSchema().getReferenceOrThrowException(LABELS), LIVE, 2
			)[0]);
			assertInstanceOf(ReferenceFulltextFormula.class,
				prepared(QueryPlanner.planQuery(context).getTextMatchesOccurrences(), 0, LIVE));
		});
	}

	/** Uses the same branch object in two sibling slots in the tree handed to planning. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds both slots occupied by the same subtree")
	void shouldBindSharedSubtreeAtEachSiblingSlot(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final FilterConstraint branch = and(textMatches("amber "), entityPrimaryKeyInSet(1, 2));
			final TextMatchesOccurrences snapshot = plan(evita, session, search(or(branch, branch)))
				.getTextMatchesOccurrences();
			assertEquals(2, snapshot.occurrences().size());
			assertSame(prepared(snapshot, 0, LIVE), prepared(snapshot, 1, LIVE));
		});
	}

	/** One reference body instance planned at two sibling slots binds the same preparation to both of its ids. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds both slots occupied by the same reference body")
	void shouldBindSharedReferenceBodyAtEachSiblingSlot(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final FilterConstraint body = referenceHaving(LABELS, textMatches("onyx "));

			final TextMatchesOccurrences snapshot = plan(evita, session, search(or(body, body)))
				.getTextMatchesOccurrences();

			assertEquals(2, snapshot.occurrences().size());
			assertArrayEquals(new int[]{1, 0, 0}, snapshot.occurrences().get(0).positions());
			assertArrayEquals(new int[]{1, 1, 0}, snapshot.occurrences().get(1).positions());
			assertInstanceOf(ReferenceFulltextFormula.class, prepared(snapshot, 0, LIVE));
			assertSame(prepared(snapshot, 0, LIVE), prepared(snapshot, 1, LIVE));
		});
	}

	/** The binding holds the text's own membership; the enclosing negation is applied by the owner filter. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds the text's own membership when own or reference text is negated")
	void shouldBindNegatedTextWhenOwnAndReferenceTextAreUnderNot(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlan ownPlan = plan(evita, session, search(not(textMatches("onyx "))));
			final QueryPlan referencePlan = plan(evita, session,
				search(not(referenceHaving(LABELS, textMatches("onyx ")))));

			final TextMatchesOccurrences own = ownPlan.getTextMatchesOccurrences();
			final TextMatchesOccurrences reference = referencePlan.getTextMatchesOccurrences();
			for (final TextMatchesOccurrences snapshot : List.of(own, reference)) {
				assertEquals(1, snapshot.occurrences().size());
				assertTrue(snapshot.occurrences().getFirst().negated());
				assertEquals(TextMatchesOccurrence.Role.NEGATED, snapshot.occurrences().getFirst().role());
			}
			assertArrayEquals(new int[]{1}, prepared(own, 0, LIVE).compute().getArray());
			assertEquals(List.of(2, 3), keys(ownPlan));
			final ReferenceFulltextFormula onyx =
				assertInstanceOf(ReferenceFulltextFormula.class, prepared(reference, 0, LIVE));
			assertTrue(onyx.matches(1, 1));
			assertFalse(onyx.matches(1, 2));
			assertEquals(List.of(2, 3), keys(referencePlan));
		});
	}

	/** An unsupported locale is a valid explicit empty formula. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds an explicit empty formula for a locale outside the schema")
	void shouldBindEmptyWhenLocaleIsNotInSchema(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = query(collection(OWNER), filterBy(entityLocaleEquals(Locale.GERMAN),
				textMatches("amber ")));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertSame(EmptyFormula.INSTANCE, prepared(snapshot, 0, LIVE));
		});
	}

	/**
	 * A stop-word-only preparation goes through the memo with analyzed tokens and yields empty membership. Both
	 * identity checks would also hold without memoization, so the reflective read of the memo is the assertion that
	 * proves the preparation was memoized.
	 */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds the memoized empty formula when the analyzer drops all words")
	void shouldBindEmptyWhenAllWordsAreDropped(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(textMatches("the and of ")), ACTIVE
			);
			final TextMatchesOccurrences first = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			final TextMatchesOccurrences second = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			assertSame(EmptyFormula.INSTANCE, prepared(first, 0, LIVE));
			assertSame(EmptyFormula.INSTANCE, prepared(second, 0, LIVE));
			final Map<?, ?> memo = field(context, "internalCache");
			assertTrue(memo.containsValue(EmptyFormula.INSTANCE));
		});
	}

	/** A declared composition with no eligible target fields has a valid empty analyzer set. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Binds empty when a composition declaration supplies no analyzers")
	void shouldBindEmptyWhenCompositionHasNoAnalyzer(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = query(collection(COMPOSITION_OWNER), filterBy(
				entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")
			));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			assertTrue(context.getSchema().getLocales().contains(Locale.ENGLISH));
			assertTrue(context.getGlobalEntityIndexIfExists(COMPOSITION_OWNER, LIVE).isPresent());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertFalse(snapshot.isEmptyIndexSelection());
			assertSame(EmptyFormula.INSTANCE, prepared(snapshot, 0, LIVE));
			assertNull(field(context, "internalCache"));
		});
	}

	/** A locale in the schema can be absent from every global fulltext index. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds an explicit empty preparation when the scope has no locale index")
	void shouldBindEmptyWhenScopeHasNoIndex(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = query(collection(OWNER), filterBy(
				scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.FRENCH), textMatches("amber ")
			));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertEquals(2, snapshot.bindings(0).size());
			for (final TextMatchesOccurrences.Binding binding : snapshot.bindings(0)) {
				assertEquals(List.of(EmptyFormula.INSTANCE), assertInstanceOf(ScopeBinding.class, binding).formulas());
			}
		});
	}

	/** Narrows a real visitor's processing scopes while leaving the query's allowed scopes intact. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Leaves a text occurrence unbound when inScope does not visit its children")
	void shouldLeaveUnboundWhenInScopeSkipsTheScope(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(evita, CATALOG, session,
				search(scope(LIVE, ARCHIVED), inScope(ARCHIVED, textMatches("amber "))), ACTIVE);
			final FilterByVisitor visitor = visitor(context);
			final QueryPlan result = visitor.getProcessingScope().doWithScope(
				Set.of(LIVE), () -> candidate(context, visitor).build()
			);
			final TextMatchesOccurrences snapshot = result.getTextMatchesOccurrences();
			assertEquals(1, snapshot.occurrences().size());
			assertTrue(snapshot.bindings(0).isEmpty());
		});
	}

	/** The fallback finds a live virtual row whose final evaluation skips the archived text. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Leaves archived text unbound when only fallback discovery visits it")
	void shouldLeaveUnboundWhenOnlyFallbackDiscoveryTranslatesText(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(scope(LIVE, ARCHIVED), or(
				referenceHaving(LABELS, entityPrimaryKeyInSet(2), inScope(ARCHIVED, textMatches("amber "))),
				entityPrimaryKeyInSet(4)
			));
			final QueryPlan result = plan(evita, session, query);
			final TextMatchesOccurrences snapshot = result.getTextMatchesOccurrences();
			assertEquals(List.of(3, 4), keys(result));
			assertEquals(1, snapshot.occurrences().size());
			assertArrayEquals(new int[]{2, 0, 1, 0}, snapshot.occurrences().getFirst().positions());
			assertTrue(snapshot.bindings(0).isEmpty());
		});
	}

	/** Facet text selects facet targets and does not become an owner search source. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Reaches the facet translator without binding its nested text")
	void shouldBindNothingWhenTextIsInExcludedSubtree(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatches eligible = textMatches("onyx ");
			final Query query = search(facetHaving(LABELS, entityHaving(textMatches("amber "))), eligible);
			final QueryPlan result = plan(evita, session, query);
			final TextMatchesOccurrences snapshot = result.getTextMatchesOccurrences();
			assertEquals(1, snapshot.occurrences().size());
			assertSame(eligible, snapshot.occurrences().getFirst().constraint());
			assertArrayEquals(new int[]{2}, snapshot.occurrences().getFirst().positions());
			assertArrayEquals(new int[]{1}, prepared(snapshot, 0, LIVE).compute().getArray());
			assertEquals(List.of(1), keys(result));
		});
	}

	/** The histogram group selector and the synthetic range filter stay outside the occurrence tree. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Keeps histogram slot text out of a neighboring eligible occurrence")
	void shouldBindOnlyEligibleTextWhenHistogramSelectsGroupByText(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatches eligible = textMatches("onyx ");
			final Query query = search(histogramHaving(LABELS, "size", 9, 11, groupHaving(textMatches("silver "))),
				eligible);
			final QueryPlan result = plan(evita, session, query);
			final TextMatchesOccurrences snapshot = result.getTextMatchesOccurrences();
			assertEquals(1, snapshot.occurrences().size());
			assertSame(eligible, snapshot.occurrences().getFirst().constraint());
			assertArrayEquals(new int[]{2}, snapshot.occurrences().getFirst().positions());
			assertArrayEquals(new int[]{1}, prepared(snapshot, 0, LIVE).compute().getArray());
			assertEquals(List.of(1), keys(result));
		});
	}

	/** Associates both text leaves with the same combined target filter, alongside an independent group filter. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates every nested text leaf with the formula of its having expression")
	void shouldAssociateNestedLeavesWhenEntityHavingHasSeveralTexts(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatchesOccurrences snapshot = plan(evita, session, search(referenceHaving(LABELS,
				entityHaving(and(textMatches("amber "), textMatches("green "))),
				groupHaving(textMatches("silver "))
			))).getTextMatchesOccurrences();
			assertEquals(3, snapshot.occurrences().size());
			final NestedBinding first = nested(snapshot, 0, LIVE, LIVE, TARGET);
			assertSame(first.formula(), nested(snapshot, 1, LIVE, LIVE, TARGET).formula());
			assertNotSame(first.formula(), nested(snapshot, 2, LIVE, LIVE, GROUP).formula());
		});
	}

	/** Proves the rewrite happened before checking its structural association. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates nested text when the counterpart rewrite bypasses the having visitor")
	void shouldAssociateNestedTextWhenReferenceIsRewrittenBidirectionally(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(referenceHaving(LINKED, entityHaving(textMatches("amber "))));
			final QueryPlan result = plan(evita, session, query);
			assertFalse(FormulaFinder.find(result.getFilter(), ReferencedOwnerExistenceFormula.class, LookUp.DEEP)
				.isEmpty());
			assertNotSame(EmptyFormula.INSTANCE, nested(result.getTextMatchesOccurrences(), 0, LIVE, LIVE, TARGET)
				.formula());
		});
	}

	/** One empty formula covers explicit target scopes that have no target index. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates one empty formula with both target scopes when no starter index exists")
	void shouldAssociateNestedTextWhenNestedScopeIsEmpty(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = query(collection("RankedOwner"), filterBy(entityLocaleEquals(Locale.ENGLISH),
				or(entityPrimaryKeyInSet(1), referenceHaving("emptyGroups",
					groupHaving(scope(LIVE, ARCHIVED), textMatches("silver "))))));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			assertTrue(context.getGlobalEntityIndexIfExists(EMPTY_GROUP, LIVE).isEmpty());
			assertTrue(context.getGlobalEntityIndexIfExists(EMPTY_GROUP, ARCHIVED).isEmpty());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertEquals(1, snapshot.bindings(0).size());
			final NestedBinding association = assertInstanceOf(NestedBinding.class, snapshot.bindings(0).getFirst());
			assertEquals(LIVE, association.scope());
			assertEquals(EMPTY_GROUP, association.targetEntityType());
			assertEquals(Set.of(LIVE, ARCHIVED), association.targetScopes());
			assertSame(EmptyFormula.INSTANCE, association.formula());
		});
	}

	/** An explicit target scope set can start from an index in a different scope than the owner. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates one target formula when an explicit target scope supplies the starter index")
	void shouldAssociateNestedTextWhenAnExplicitScopeHasAnIndex(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(scope(ARCHIVED), or(entityPrimaryKeyInSet(4),
				referenceHaving(LABELS, groupHaving(scope(LIVE, ARCHIVED), textMatches("silver ")))));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			assertTrue(context.getGlobalEntityIndexIfExists(GROUP, ARCHIVED).isEmpty());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertEquals(1, snapshot.bindings(0).size());
			final NestedBinding association = assertInstanceOf(NestedBinding.class, snapshot.bindings(0).getFirst());
			assertEquals(ARCHIVED, association.scope());
			assertEquals(GROUP, association.targetEntityType());
			assertEquals(Set.of(LIVE, ARCHIVED), association.targetScopes());
			assertArrayEquals(new int[]{1}, association.formula().compute().getArray());
		});
	}

	/** The missing archived group index is schema-checked without producing a separate membership formula. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates only the planned target scope when one target index is missing")
	void shouldAssociateOnlyIndexedTargetScopeWhenAnotherTargetIndexIsMissing(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(scope(LIVE, ARCHIVED),
				referenceHaving(LABELS, groupHaving(textMatches("silver "))));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			assertTrue(context.getGlobalEntityIndexIfExists(GROUP, LIVE).isPresent());
			assertTrue(context.getGlobalEntityIndexIfExists(GROUP, ARCHIVED).isEmpty());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertEquals(2, snapshot.bindings(0).size());
			assertEquals(Set.of(LIVE, ARCHIVED),
				Set.copyOf(snapshot.bindings(0).stream().map(TextMatchesOccurrences.Binding::scope).toList()));
			for (final TextMatchesOccurrences.Binding binding : snapshot.bindings(0)) {
				final NestedBinding nested = assertInstanceOf(NestedBinding.class, binding);
				assertEquals(GROUP, nested.targetEntityType());
				assertEquals(Set.of(LIVE), nested.targetScopes());
				assertArrayEquals(new int[]{1}, nested.formula().compute().getArray());
			}
		});
	}

	/** A combined nested formula includes disjoint target keys from both explicitly requested scopes. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Publishes one combined association for the explicit target scope set")
	void shouldCarryEntireTargetScopeSetWhenNestedFormulaSpansScopes(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(referenceHaving(LABELS,
				entityHaving(scope(LIVE, ARCHIVED), textMatches("copper "))));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			assertTrue(context.getGlobalEntityIndexIfExists(TARGET, LIVE).orElseThrow()
				.getAllPrimaryKeys().contains(1));
			assertArrayEquals(new int[]{101},
				context.getGlobalEntityIndexIfExists(TARGET, ARCHIVED).orElseThrow().getAllPrimaryKeys().getArray());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertEquals(1, snapshot.bindings(0).size());
			final NestedBinding nested = assertInstanceOf(NestedBinding.class, snapshot.bindings(0).getFirst());
			assertEquals(LIVE, nested.scope());
			assertEquals(TARGET, nested.targetEntityType());
			assertEquals(Set.of(LIVE, ARCHIVED), nested.targetScopes());
			assertArrayEquals(new int[]{1, 101}, nested.formula().compute().getArray());
			assertThrows(UnsupportedOperationException.class, () -> nested.targetScopes().clear());
		});
	}

	/** Exercises identity deduplication with separate preparations of the same target membership. */
	@Test
	@Tag(REFERENCE)
	@DisplayName("Deduplicates a repeated nested formula and preserves a distinct preparation for the same scopes")
	void shouldKeepDistinctNestedFormulasWhenTargetAndScopesAreEqual() {
		final EntityHaving origin = entityHaving(textMatches("amber "));
		final ReferenceHaving reference = referenceHaving(LABELS, origin);
		final FilterBy filter = filterBy(reference);
		final TextMatchesOccurrenceBinder binder =
			new TextMatchesOccurrenceBinder(filter, TextMatchesOccurrence.enumerate(filter));
		final Set<Scope> targetScopes = Set.of(LIVE, ARCHIVED);
		final Formula first = new ConstantFormula(new BaseBitmap(1));
		final Formula second = new ConstantFormula(new BaseBitmap(1));

		binder.enter(filter);
		binder.enter(reference);
		binder.enter(origin);
		binder.bindNested(origin, new NestedBinding(LIVE, TARGET, targetScopes, first));
		binder.bindNested(origin, new NestedBinding(LIVE, TARGET, Set.of(ARCHIVED, LIVE), first));
		binder.bindNested(origin, new NestedBinding(LIVE, TARGET, targetScopes, second));
		binder.leave();
		binder.leave();
		binder.leave();

		final List<Formula> formulas = binder.freeze().bindings(0).stream()
			.map(NestedBinding.class::cast).map(NestedBinding::formula).toList();
		assertEquals(2, formulas.size());
		assertTrue(formulas.stream().anyMatch(formula -> formula == first));
		assertTrue(formulas.stream().anyMatch(formula -> formula == second));
	}

	/** Two visitors use the same materialized nested plan but publish independent associations. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates nested membership again when a later candidate hits the nested memo")
	void shouldAssociateNestedTextWhenLaterCandidateHitsNestedMemo(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(referenceHaving(LABELS, entityHaving(textMatches("amber ")))), ACTIVE
			);
			final TextMatchesOccurrences first = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			final TextMatchesOccurrences second = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			final Formula combined = nested(first, 0, LIVE, LIVE, TARGET).formula();
			assertNotSame(EmptyFormula.INSTANCE, combined);
			assertSame(combined, nested(second, 0, LIVE, LIVE, TARGET).formula());
		});
	}

	/** Seeds the nested memo with a real scorer whose identity the ranked context has never bound. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Fails ranking when the memoized target scorer has no occurrence binding")
	void shouldRejectUnboundMappedTargetScorer(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final TextMatches text = textMatches("amber ");
			final Query targetQuery = query(collection(TARGET),
				filterBy(entityLocaleEquals(Locale.ENGLISH), text));
			final FulltextFormula targetScorer = assertInstanceOf(FulltextFormula.class,
				prepared(plan(evita, session, targetQuery).getTextMatchesOccurrences(), 0, LIVE));
			assertTrue(targetScorer.getFulltextScores(new int[]{1}, Map.of()).composites()[0] != 0);

			final Query ranked = query(collection(OWNER),
				filterBy(entityLocaleEquals(Locale.ENGLISH), referenceHaving(LABELS, entityHaving(text))),
				orderBy(relevanceText()), require(queryTelemetry(textRanking())));
			final QueryPlanningContext context = context(evita, CATALOG, session, ranked, null);
			final GlobalEntityIndex targetIndex = context.getGlobalEntityIndexIfExists(TARGET, LIVE).orElseThrow();
			context.computeOnlyOnce(List.of(targetIndex), filterBy(text), () -> targetScorer);

			final GenericEvitaInternalError error = assertThrows(GenericEvitaInternalError.class,
				() -> QueryPlanner.planQuery(context));
			assertEquals("A surviving mapped-target scorer must have an occurrence binding.", error.getMessage());
		});
	}

	/** Re-enters the original path while varying the processed scope set in the text memo key. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Retains distinct preparations for one occurrence and scope")
	void shouldKeepDistinctFormulasWhenOneOccurrenceIsTranslatedInDifferentScopeSets(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(scope(LIVE, ARCHIVED), textMatches("amber ")), ACTIVE
			);
			final FilterByVisitor visitor = visitor(context);
			visitor.getProcessingScope().doWithScope(Set.of(LIVE), () -> {
				visitor.visit(context.getFilterBy());
				return null;
			});
			visitor.visit(context.getFilterBy());
			final TextMatchesOccurrences snapshot = visitor.getTextMatchesOccurrences();
			assertEquals(2, snapshot.bindings(0).size());
			final ScopeBinding live = snapshot.bindings(0).stream().map(ScopeBinding.class::cast)
				.filter(binding -> binding.scope() == LIVE).findFirst().orElseThrow();
			assertEquals(2, live.formulas().size());
			assertInstanceOf(FulltextFormula.class, live.formulas().get(0));
			assertInstanceOf(FulltextFormula.class, live.formulas().get(1));
			assertNotSame(live.formulas().get(0), live.formulas().get(1));
		});
	}

	/** Verifies memoized nonempty preparations are associated independently of the visitor that created them. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Binds the same formula on a later candidate's preparation memo hit")
	void shouldBindOnMemoHitWhenLaterCandidateReusesPreparation(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(textMatches("amber ")), ACTIVE
			);
			final TextMatchesOccurrences first = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			final TextMatchesOccurrences second = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			assertInstanceOf(FulltextFormula.class, prepared(first, 0, LIVE));
			assertSame(prepared(first, 0, LIVE), prepared(second, 0, LIVE));
		});
	}

	/** Inspects the active visitor after validation fails before recording a formula. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Leaves the binding empty when a place selector is invalid")
	void shouldThrowBeforeBindingWhenSelectorIsInvalid(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(textMatches("amber ", inAttribute("unknown"))), ACTIVE
			);
			final FilterByVisitor visitor = visitor(context);
			assertThrows(EvitaInvalidUsageException.class, () -> visitor.visit(context.getFilterBy()));
			assertTrue(visitor.getTextMatchesOccurrences().bindings(0).isEmpty());
		});
	}

	/** Requests collection with the event-creating constructor used by the root planner. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Publishes the normalized filter's positions and binding when occurrence collection is requested")
	void shouldPublishNormalizedPositionsWhenDemandIsGiven(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query submitted = search(or(textMatches("amber ")));
			assertArrayEquals(new int[]{1, 0},
				TextMatchesOccurrence.enumerate(submitted.getFilterBy()).getFirst().positions());
			final Query normalized = submitted.normalizeQuery();
			assertNotSame(submitted, normalized);
			final TextMatchesOccurrences snapshot = plan(evita, session, normalized).getTextMatchesOccurrences();
			assertEquals(1, snapshot.occurrences().size());
			assertSame(normalized.getFilterBy().getChildren()[1], snapshot.occurrences().getFirst().constraint());
			assertArrayEquals(new int[]{1}, snapshot.occurrences().getFirst().positions());
			assertInstanceOf(FulltextFormula.class, prepared(snapshot, 0, LIVE));
		});
	}

	/** Different visitors freeze independently and builders reusing a visitor share its snapshot. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Publishes per-visitor immutable snapshots and reuses them across builders")
	void shouldPublishOwnSnapshotPerCandidateWhenBuiltFromSeparateVisitors(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(textMatches("amber ")), ACTIVE
			);
			final FilterByVisitor firstVisitor = visitor(context);
			final QueryPlanBuilder first = candidate(context, firstVisitor);
			final TextMatchesOccurrences snapshot = first.build().getTextMatchesOccurrences();
			final QueryPlanBuilder variant = new QueryPlanBuilder(
				context, first.getFilterFormula(), firstVisitor, first.getTargetIndexes(),
				first.getPrefetchFormulaVisitor()
			);
			final TextMatchesOccurrences other = candidate(context, visitor(context)).build()
				.getTextMatchesOccurrences();
			assertSame(snapshot, variant.build().getTextMatchesOccurrences());
			assertNotSame(snapshot, other);
			assertSame(prepared(snapshot, 0, LIVE), prepared(other, 0, LIVE));
			assertThrows(UnsupportedOperationException.class, () -> snapshot.bindings(0).clear());
			assertThrows(GenericEvitaInternalError.class, () -> firstVisitor.getTextMatchesOccurrenceBinder()
				.bindFormulas(Map.of(LIVE, EmptyFormula.INSTANCE), null));
		});
	}

	/** Runs the production verification branches before inspecting the winner. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Publishes the winner after alternative index and caching plans are verified")
	void shouldPlanWithSnapshotsWhenAlternativesAreVerified(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = query(collection(OWNER), filterBy(entityLocaleEquals(Locale.ENGLISH),
				textMatches("amber "), referenceHaving(LINKED, entityPrimaryKeyInSet(1)),
				entityPrimaryKeyBetween(1, 2)),
				require(debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
			final QueryPlanningContext context = context(evita, CATALOG, session, query, ACTIVE);
			final IndexSelectionVisitor selection = new IndexSelectionVisitor(context);
			selection.visit(query.getFilterBy());
			assertEquals(2, selection.getTargetIndexes().stream().filter(TargetIndexes::isEligibleForSeparateQueryPlan)
				.count());
			final QueryPlan result = QueryPlanner.planQuery(context);
			assertFalse(FormulaFinder.find(result.getFilter(), EntityPrimaryKeyRangeFormula.class, LookUp.DEEP)
				.isEmpty());
			assertInstanceOf(FulltextFormula.class, prepared(result.getTextMatchesOccurrences(), 0, LIVE));
		});
	}

	/** The throwaway validation pass must leave the empty plan's enumeration unbound. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Publishes unbound ids and the empty-index flag when index selection is empty")
	void shouldPublishUnboundEnumerationWhenIndexSelectionIsEmpty(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(textMatches("amber "), referenceHaving(LABELS, entityPrimaryKeyInSet(999)));
			final TextMatchesOccurrences snapshot = plan(evita, session, query).getTextMatchesOccurrences();
			assertTrue(snapshot.isEmptyIndexSelection());
			assertEquals(1, snapshot.occurrences().size());
			assertTrue(snapshot.bindings(0).isEmpty());
		});
	}

	/** Nested planning stays inactive even when passed a context eligible for root collection. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Publishes the shared empty snapshot from nested planning")
	void shouldPublishEmptyWhenPlanIsNested(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, CATALOG, session, search(textMatches("amber ")), ACTIVE
			);
			assertSame(TextMatchesOccurrences.EMPTY, QueryPlanner.planNestedQuery(context, () -> "nested search")
				.getTextMatchesOccurrences());
			assertNull(field(context, "textMatchesOccurrenceEnumeration"));
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(CATALOG);
			final EntityCollection collection =
				(EntityCollection) catalog.getCollectionForEntityOrThrowException(GROUP);
			final Query query = query(collection(GROUP), filterBy(
				scope(ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")
			));
			final EvitaRequest request = new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null);
			final QueryPlanningContext nested =
				collection.createQueryContext(context, request, context.getEvitaSession());
			assertSame(TextMatchesOccurrenceDemand.NONE, nested.getTextMatchesOccurrenceDemand());
			assertSame(TextMatchesOccurrences.EMPTY, QueryPlanner.planNestedQuery(nested, () -> "empty nested search")
				.getTextMatchesOccurrences());
		});
	}

	/** Production demand resolution is lazy and ordinary telemetry does not trigger collection. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Leaves enumeration unallocated with no demand, including both telemetry modes")
	void shouldDoNoWorkWhenQueryAsksForNothing(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final RequireConstraint[] telemetry = {null, queryTelemetry(), queryTelemetry(QueryConstraints.plan())};
			for (final RequireConstraint require : telemetry) {
				final Query query = query(collection(OWNER),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")),
					require == null ? null : require(require));
				final QueryPlanningContext context = context(evita, CATALOG, session, query, null);
				assertNull(field(context, "textMatchesOccurrenceDemand"));
				assertEquals(require != null, context.getCurrentStep() != null);
				assertSame(TextMatchesOccurrences.EMPTY, QueryPlanner.planQuery(context).getTextMatchesOccurrences());
				assertSame(TextMatchesOccurrenceDemand.NONE, context.getTextMatchesOccurrenceDemand());
				assertNull(field(context, "textMatchesOccurrenceEnumeration"));
			}
		});
	}

	/**
	 * Resolves every combination of independently requested text and explanation records.
	 *
	 * @param matching whether text matching is requested
	 * @param ranking whether ranking is requested
	 * @param explaining whether named keys are requested
	 * @param evita engine holding the shared dataset
	 */
	@ParameterizedTest
	@CsvSource({
		"false, false, false", "true, false, false", "false, true, false", "false, false, true",
		"true, true, false", "true, false, true", "false, true, true", "true, true, true"
	})
	@UseDataSet(DATA)
	void shouldResolveEveryTelemetryDemandCombination(
		boolean matching, boolean ranking, boolean explaining, @Nonnull Evita evita
	) {
		final Query query = query(collection(OWNER), require(queryTelemetry(
			matching ? textMatching(expandedTerms(3)) : null,
			ranking ? textRanking() : null,
			explaining ? explainMissingPrimaryKeys(4, -2, 0, 4) : null
		)));
		evita.queryCatalog(CATALOG, session -> {
			final TextMatchesOccurrenceDemand demand =
				context(evita, CATALOG, session, query, null).getTextMatchesOccurrenceDemand();

			assertEquals(matching, demand.contains(TEXT_MATCHING));
			assertEquals(ranking, demand.contains(RANKING));
			assertEquals(explaining, demand.contains(EXPLAINED_ENTITIES));
			assertFalse(demand.contains(OCCURRENCE_FORMULAS));
			assertArrayEquals(explaining ? new int[]{-2, 0, 4} : new int[0], demand.getExplainedPrimaryKeys());
			assertEquals(
				matching ? 3 : DEFAULT_EXPANDED_TERMS_LIMIT, demand.getExpandedTermsLimit()
			);
			assertEquals(matching || ranking || explaining, demand.needsPreparationEvidence());
			if (!(matching || ranking || explaining)) {
				assertSame(TextMatchesOccurrenceDemand.NONE, demand);
			}
		});
	}

	/** Checks that every candidate borrows evidence of the preparation it binds. */
	@Nested
	@DisplayName("Preparation evidence")
	class PreparationEvidence {
		private static final TextMatchesOccurrenceDemand DETAILS = TextMatchesOccurrenceDemand.of(TEXT_MATCHING);

		/** Ranking uses the same word and place identities with or without the expansion record. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Collects expansion and budget evidence only when text matching is requested")
		void shouldCollectExpansionEvidenceOnlyWhenTextMatchingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				for (final Map.Entry<String, String> searchTerm :
					List.of(Map.entry(OWNER, "onyx"), Map.entry("RankedOwner", "copper"))) {
					final FilterBy filter = filterBy(
						entityLocaleEquals(Locale.ENGLISH), textMatches(searchTerm.getValue() + " "));
					final Query ranking = query(collection(searchTerm.getKey()), filter, orderBy(relevanceText()),
						require(queryTelemetry(textRanking())));
					final QueryPlanningContext rankingContext = context(evita, CATALOG, session, ranking, null);
					final QueryPlan rankingPlan = QueryPlanner.planQuery(rankingContext);
					assertTrue(rankingContext.getTextMatchesOccurrenceDemand().contains(RANKING));
					assertFalse(rankingContext.getTextMatchesOccurrenceDemand().contains(TEXT_MATCHING));
					final FulltextPreparationEvidence rankingEvidence =
						preparationInScope(rankingPlan.getTextMatchesOccurrences(), 0, LIVE).preparations().getFirst();

					final Query both = query(collection(searchTerm.getKey()), filter, orderBy(relevanceText()),
						require(queryTelemetry(textMatching(), textRanking())));
					final QueryPlan bothPlan = QueryPlanner.planQuery(context(evita, CATALOG, session, both, null));
					final FulltextPreparationEvidence bothEvidence =
						preparationInScope(bothPlan.getTextMatchesOccurrences(), 0, LIVE).preparations().getFirst();
					assertEquals(List.of(0), rankingEvidence.originalWordByCompactedIndex());
					assertEquals(bothEvidence.words(), rankingEvidence.words());
					assertTrue(rankingEvidence.words().stream().flatMap(word -> word.groups().stream())
						.allMatch(group -> group.variants().isEmpty()));
					assertFalse(rankingEvidence.places().isEmpty());
					assertEquals(bothEvidence.places(), rankingEvidence.places());

					final QueryTelemetry telemetry = bothPlan.execute().getExtraResult(QueryTelemetry.class);
					assertNotNull(telemetry);
					assertNotNull(telemetry.getTextMatching());
					final TextSearch search = telemetry.getTextMatching().searches().getFirst();
					assertTrue(search.preparation().words().getFirst().groups().getFirst().expansions().stream()
						.anyMatch(row -> row.term().equals(searchTerm.getValue())));
					assertFalse(search.preparation().words().getFirst().groups().getFirst().variants().isEmpty());
					assertEquals(1, search.preparation().budget().size());
					if (OWNER.equals(searchTerm.getKey())) {
						assertNull(search.preparation().budget().getFirst().lifting(), searchTerm.getKey());
					} else {
						assertEquals(1, search.preparation().budget().getFirst().lifting().attempts(),
							searchTerm.getKey());
					}

					assertNull(rankingEvidence.searchExpansion());
					assertNull(rankingPlan.execute().getExtraResult(QueryTelemetry.class).getTextMatching());
				}
			});
		}

		/** Alternatives share the memo result and its associated evidence. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Binds the same evidence on a later candidate's memo hit")
		void shouldBindSameEvidenceWhenLaterCandidateHitsMemo(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(textMatches("amber ")), DETAILS
				);
				final TextMatchesOccurrences first = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				final TextMatchesOccurrences second = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				assertSame(prepared(first, 0, LIVE), prepared(second, 0, LIVE));
				assertSame(preparationInScope(first, 0, LIVE).preparations().getFirst(),
					preparationInScope(second, 0, LIVE).preparations().getFirst());
			});
		}

		/** Discovery or a replan can reach the same memo key before the main filter binds it. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Fills evidence even when the first visitor has no binder")
		void shouldFillEvidenceWhenBinderFreeVisitorMissesFirst(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(textMatches("amber ")), DETAILS
				);
				visitor(context, false).visit(context.getFilterBy());
				final Map<?, FulltextPreparationEvidence> memo = field(context, "fulltextPreparationEvidence");
				assertEquals(1, memo.size());
				final FulltextPreparationEvidence first = memo.values().iterator().next();
				assertTrue(first.isFilled());

				final TextMatchesOccurrences second = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				assertSame(first, preparationInScope(second, 0, LIVE).preparations().getFirst());
			});
		}

		/** The shared word split can depend on the complete processed scope set. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Keeps distinct evidence and formulas for different processed scope sets")
		void shouldKeepDistinctEvidenceWhenScopeSetsDiffer(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(scope(LIVE, ARCHIVED), textMatches("amber ")), DETAILS
				);
				final ScopeBinding binding = visitTwoScopeSets(context);
				assertEquals(2, binding.formulas().size());
				assertNotSame(binding.formulas().get(0), binding.formulas().get(1));
				assertEquals(2, binding.preparations().size());
				assertNotSame(binding.preparations().get(0), binding.preparations().get(1));
			});
		}

		/** Repeated visits to an early exit borrow the same shared evidence and bind once. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Deduplicates a pre-memo exit by its shared reason evidence")
		void shouldBindSharedReasonWhenPreparationEndsBeforeMemo(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final Query query = query(collection(OWNER), filterBy(entityLocaleEquals(Locale.GERMAN),
					textMatches("amber ")), require(queryTelemetry()));
				final QueryPlanningContext context = context(evita, CATALOG, session, query, DETAILS);
				final FilterByVisitor visitor = visitor(context);
				visitor.visit(context.getFilterBy());
				visitor.visit(context.getFilterBy());
				final ScopeBinding binding = preparationInScope(visitor.getTextMatchesOccurrences(), 0, LIVE);
				assertEquals(List.of(EmptyFormula.INSTANCE), binding.formulas());
				assertEquals(1, binding.preparations().size());
				assertSame(FulltextPreparationEvidence.sharedEmpty(EmptyReason.LOCALE_NOT_IN_SCHEMA),
					binding.preparations().getFirst());
			});
		}

		/** Two misses can return the shared empty formula while describing separate preparations. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Preserves both empty preparations when their keys differ")
		void shouldKeepBothEmptyPreparationsWhenMemoKeysDiffer(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(scope(LIVE, ARCHIVED), textMatches("the and of ")), DETAILS
				);
				final ScopeBinding binding = visitTwoScopeSets(context);
				assertEquals(List.of(EmptyFormula.INSTANCE, EmptyFormula.INSTANCE), binding.formulas());
				assertEquals(2, binding.preparations().size());
				assertNotSame(binding.preparations().get(0), binding.preparations().get(1));
				assertTrue(binding.preparations().stream().allMatch(
					evidence -> evidence.emptyReason() == EmptyReason.ALL_WORDS_DROPPED
				));
			});
		}

		/** Source positions are outside the preparation key. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Shares preparation evidence across two equal text occurrences")
		void shouldShareEvidenceWhenEqualTextStandsAtTwoPaths(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(and(textMatches("amber "), not(textMatches("amber ")))), DETAILS
				);
				final TextMatchesOccurrences occurrences = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				assertSame(preparationInScope(occurrences, 0, LIVE).preparations().getFirst(),
					preparationInScope(occurrences, 1, LIVE).preparations().getFirst());
			});
		}

		/** A nested context forwards its evidence lookup to the root, whose demand controls allocation. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Uses the root memo and demand from a nested context")
		void shouldDelegateEvidenceToRootWhenContextIsNested(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatches text = textMatches("amber ");
				final QueryPlanningContext root = context(evita, CATALOG, session, search(text), DETAILS);
				final QueryPlanningContext nested = nestedForLocale(evita, root, Locale.ENGLISH, text);
				final List<EntityIndex> indexes = List.of(root.getGlobalEntityIndexIfExists(OWNER, LIVE).orElseThrow());
				assertSame(TextMatchesOccurrenceDemand.NONE, nested.getTextMatchesOccurrenceDemand());
				assertSame(DETAILS, nested.getRootTextMatchesOccurrenceDemand());
				final FulltextPreparationEvidence evidence = root.getFulltextPreparationEvidence(indexes, text, 7L);
				assertNotNull(evidence);
				assertSame(evidence, nested.getFulltextPreparationEvidence(indexes, text, 7L));

				final QueryPlanningContext inactive = context(evita, CATALOG, session, search(text), ACTIVE);
				assertNull(nestedForLocale(evita, inactive, Locale.ENGLISH, text)
					.getFulltextPreparationEvidence(indexes, text, 7L));
				assertNull(field(inactive, "fulltextPreparationEvidence"));
			});
		}

		/** Each key input independently distinguishes both memo entries, including a nested caller's locale. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Hits and misses both memo tables for the same key inputs")
		void shouldUseSameKeyWhenMemoInputsMatch(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatches text = textMatches("amber ");
				final QueryPlanningContext root = context(evita, CATALOG, session, search(text), DETAILS);
				final List<EntityIndex> live = List.of(root.getGlobalEntityIndexIfExists(OWNER, LIVE).orElseThrow());
				final List<EntityIndex> archived = List.of(
					root.getGlobalEntityIndexIfExists(OWNER, ARCHIVED).orElseThrow()
				);
				final QueryPlanningContext french = nestedForLocale(evita, root, Locale.FRENCH, text);
				final FulltextPreparationEvidence evidence = root.getFulltextPreparationEvidence(live, text, 5L, 7L);
				final Formula original = root.computeOnlyOnce(live, text, () -> new ConstantFormula(new BaseBitmap(1)),
					5L, 7L);
				assertNotNull(evidence);
				assertMemoLookup(root, live, textMatches("amber "), 7L, original, evidence, true);
				assertMemoLookup(root, archived, text, 7L, original, evidence, false);
				assertMemoLookup(root, live, textMatches("onyx "), 7L, original, evidence, false);
				assertMemoLookup(french, live, text, 7L, original, evidence, false);
				assertMemoLookup(root, live, text, 8L, original, evidence, false);
			});
		}

		@Test
		@UseDataSet(DATA)
		@DisplayName("An existing formula memo entry without evidence does not publish an unfilled placeholder")
		void shouldKeepEvidenceUnavailableOnAlreadyMemoizedFormula(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final TextMatches text = textMatches("amber ");
				final QueryPlanningContext root = context(evita, CATALOG, session, search(text), DETAILS);
				final List<EntityIndex> indexes = List.of(root.getGlobalEntityIndexIfExists(OWNER, LIVE).orElseThrow());

				root.computeOnlyOnce(indexes, text, () -> new ConstantFormula(new BaseBitmap(1)), 7L);

				assertNull(root.getFulltextPreparationEvidence(indexes, text, 7L));
			});
		}

		/** Evidence still being prepared must never reach a published registry. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Rejects publishing evidence that was never filled")
		void shouldRejectUnfilledEvidenceWhenPublishing(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(textMatches("the and of ")), DETAILS
				);
				final TextMatchesOccurrences occurrences = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				final List<Formula> formulas = preparationInScope(occurrences, 0, LIVE).formulas();
				final FulltextPreparationEvidence unfilledEvidence = new FulltextPreparationEvidence();
				final ScopeBinding unfilled = new ScopeBinding(LIVE, formulas, List.of(unfilledEvidence));
				final TextMatchesOccurrences invalid = new TextMatchesOccurrences(
					occurrences.occurrences(), Map.of(0, List.of(unfilled)), false, Map.of()
				);

				final GenericEvitaInternalError failure =
					assertThrows(GenericEvitaInternalError.class, () -> TextMatchesIdRegistry.of(invalid));

				assertEquals(
					"Fulltext preparation evidence for source 0, scope LIVE was published before it was filled.",
					failure.getMessage()
				);
			});
		}

		/** Only an explicitly absent preparation leaves the bound formula without detail. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Publishes the search without detail when evidence is unavailable")
		void shouldOmitDetailWhenPreparationIsMissing(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(textMatches("the and of ")), DETAILS
				);
				final TextMatchesOccurrences occurrences = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				final List<Formula> formulas = preparationInScope(occurrences, 0, LIVE).formulas();

				final ScopeBinding binding = new ScopeBinding(LIVE, formulas, List.of());
				final TextMatchesOccurrences incomplete = new TextMatchesOccurrences(
					occurrences.occurrences(), Map.of(0, List.of(binding)), false, Map.of()
				);
				final TextMatchingExplanation record = TextMatchingExplanationFactory.create(
					TextMatchesIdRegistry.of(incomplete), context.getFilterBy(), Locale.ENGLISH,
					DEFAULT_EXPANDED_TERMS_LIMIT
				);
				final TextSearch search = record.searches().getFirst();
				assertEquals(MATCHES_NOTHING, search.outcome());
				assertNull(search.emptyReason());
				assertNull(search.preparation());
				assertEquals("""
					textMatches('the and of\s') · source 0 · en · LIVE · MATCHES_NOTHING
					path: filterBy › textMatches""", record.toString());
			});
		}

		/** The first prepared formula supplies the detail when an earlier pair contains the shared empty formula. */
		@Test
		@UseDataSet(DATA)
		@DisplayName("Selects the first prepared pair and keeps the first pair for an empty scope")
		void shouldUseFirstPreparedPairWhenScopeHasSeveralPairs(@Nonnull Evita evita) {
			evita.queryCatalog(CATALOG, session -> {
				final QueryPlanningContext context = context(
					evita, CATALOG, session, search(textMatches("amber ")), DETAILS
				);
				final TextMatchesOccurrences occurrences = candidate(context, visitor(context)).build()
					.getTextMatchesOccurrences();
				final ScopeBinding prepared = preparationInScope(occurrences, 0, LIVE);
				final FulltextPreparationEvidence first = FulltextPreparationEvidence.sharedEmpty(EmptyReason.NO_WORDS);
				final FulltextPreparationEvidence second =
					FulltextPreparationEvidence.sharedEmpty(EmptyReason.NO_TEXT_IN_LOCALE);
				final ScopeBinding mixed = new ScopeBinding(
					LIVE, List.of(EmptyFormula.INSTANCE, prepared.formulas().getFirst()),
					List.of(first, prepared.preparations().getFirst())
				);
				final ScopeBinding empty = new ScopeBinding(
					ARCHIVED, List.of(EmptyFormula.INSTANCE, EmptyFormula.INSTANCE), List.of(first, second)
				);
				final TextMatchesOccurrences pairs = new TextMatchesOccurrences(
					occurrences.occurrences(), Map.of(0, List.of(empty, mixed)), false, Map.of()
				);
				final List<TextSearch> searches = TextMatchingExplanationFactory.create(
					TextMatchesIdRegistry.of(pairs), context.getFilterBy(), Locale.ENGLISH, DEFAULT_EXPANDED_TERMS_LIMIT
				).searches();
				assertEquals(PREPARED, searches.getFirst().outcome());
				final List<QueryWord> published = searches.getFirst().preparation().words();
				// Expansion rows come from the expansion evidence; every other word fact comes from the pair verbatim.
				final List<QueryWord> outcomesOnly = published.stream()
					.map(word -> new QueryWord(word.word(), word.text(), word.startOffset(), word.endOffset(),
						word.unfinished(), word.parts(), word.groups().stream().map(group -> new WordInGroup(
							group.group(), group.outcomes(), List.of(), List.of(), List.of(), List.of()
						)).toList()))
					.toList();
				assertEquals(prepared.preparations().getFirst().words(), outcomesOnly);
				assertTrue(published.getFirst().groups().getFirst()
					.expansions().stream().anyMatch(row -> row.term().equals("amber")));
				assertNull(searches.getFirst().emptyReason());
				assertEquals(MATCHES_NOTHING, searches.getLast().outcome());
				assertEquals(EmptyReason.NO_WORDS, searches.getLast().emptyReason());
			});
		}

		/** Asserts one lookup relative to the original key, then repeats the lookup. */
		private void assertMemoLookup(
			@Nonnull QueryPlanningContext context, @Nonnull List<EntityIndex> indexes, @Nonnull TextMatches text,
			long key, @Nonnull Formula original, @Nonnull FulltextPreparationEvidence originalEvidence, boolean hit
		) {
			final FulltextPreparationEvidence evidence = context.getFulltextPreparationEvidence(indexes, text, 5L, key);
			final Formula formula = context.computeOnlyOnce(indexes, text, () -> new ConstantFormula(new BaseBitmap(2)),
				5L, key);
			assertNotNull(evidence);
			assertEquals(hit, formula == original);
			assertEquals(hit, evidence == originalEvidence);
			assertSame(formula, context.computeOnlyOnce(indexes, text, () -> fail("Expected a memo hit"), 5L, key));
			assertSame(evidence, context.getFulltextPreparationEvidence(indexes, text, 5L, key));
		}

		/** Visits one position first for the live scope alone and then for both scopes. */
		@Nonnull
		private ScopeBinding visitTwoScopeSets(@Nonnull QueryPlanningContext context) {
			final FilterByVisitor visitor = visitor(context);
			visitor.getProcessingScope().doWithScope(Set.of(LIVE), () -> {
				visitor.visit(context.getFilterBy());
				return null;
			});
			visitor.visit(context.getFilterBy());
			return preparationInScope(visitor.getTextMatchesOccurrences(), 0, LIVE);
		}

		/** Creates a nested context through the collection's production entry point. */
		@Nonnull
		private QueryPlanningContext nestedForLocale(
			@Nonnull Evita evita, @Nonnull QueryPlanningContext parent, @Nonnull Locale locale,
			@Nonnull TextMatches text
		) {
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(CATALOG);
			final EntityCollection collection =
				(EntityCollection) catalog.getCollectionForEntityOrThrowException(OWNER);
			final Query query = query(collection(OWNER), filterBy(entityLocaleEquals(locale), text));
			final EvitaRequest request = new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null);
			return collection.createQueryContext(parent, request, parent.getEvitaSession());
		}

		/** Finds the direct binding of a source in one owner scope. */
		@Nonnull
		private ScopeBinding preparationInScope(
			@Nonnull TextMatchesOccurrences occurrences, int source, @Nonnull Scope scope
		) {
			return occurrences.bindings(source).stream()
				.filter(binding -> binding.scope() == scope)
				.map(ScopeBinding.class::cast).findFirst().orElseThrow();
		}
	}

	/** Wraps test constraints with a collection and locale. */
	@Nonnull
	private static Query search(@Nonnull FilterConstraint... filters) {
		final List<FilterConstraint> children = new ArrayList<>(filters.length + 1);
		children.add(entityLocaleEquals(Locale.ENGLISH));
		children.addAll(List.of(filters));
		return query(collection(OWNER), filterBy(children.toArray(FilterConstraint[]::new)));
	}

	/** Plans through the normal root planner using an explicitly opted-in request. */
	@Nonnull
	private static QueryPlan plan(@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query) {
		return QueryPlanner.planQuery(context(evita, CATALOG, session, query, ACTIVE));
	}

	/** Configures a main-filter visitor over the real global indexes like the planner's default candidate. */
	@Nonnull
	private static FilterByVisitor visitor(@Nonnull QueryPlanningContext context) {
		return visitor(context, true);
	}

	/** Configures the same visit with optional binding of text occurrences. */
	@Nonnull
	private static FilterByVisitor visitor(@Nonnull QueryPlanningContext context, boolean bind) {
		final List<GlobalEntityIndex> indexes = context.getScopes().stream()
			.flatMap(scope -> context.getGlobalEntityIndexIfExists(context.getEntityType(), scope).stream()).toList();
		final TargetIndexes<GlobalEntityIndex> target = new TargetIndexes<>("global", GlobalEntityIndex.class, indexes);
		return new FilterByVisitor(context, List.of(target), target,
			bind ?
				new TextMatchesOccurrenceBinder(context.getFilterBy(), context.getTextMatchesOccurrenceEnumeration()) :
				null);
	}

	/** Builds the candidate recipe from the active visitor using the same processing as the planner. */
	@Nonnull
	private static QueryPlanBuilder candidate(@Nonnull QueryPlanningContext context, @Nonnull FilterByVisitor visitor) {
		final TargetIndexes<?> target = field(visitor, "indexSetToUse");
		final PrefetchFormulaVisitor prefetch = new PrefetchFormulaVisitor(context, target);
		visitor.visit(context.getFilterBy());
		final Formula formula = context.analyse(visitor.getFormula(new FormulaOptimizer(), prefetch));
		return new QueryPlanBuilder(context, formula, visitor, target, prefetch);
	}

	/** Checks that precisely one preparation is recorded for the given scope. */
	@Nonnull
	private static Formula prepared(@Nonnull TextMatchesOccurrences snapshot, int id, @Nonnull Scope scope) {
		assertEquals(1, snapshot.bindings(id).size());
		final ScopeBinding binding = assertInstanceOf(ScopeBinding.class, snapshot.bindings(id).getFirst());
		assertEquals(scope, binding.scope());
		assertEquals(1, binding.formulas().size());
		return binding.formulas().getFirst();
	}

	/** Checks one combined target association. */
	@Nonnull
	private static NestedBinding nested(
		@Nonnull TextMatchesOccurrences snapshot, int id, @Nonnull Scope ownerScope, @Nonnull Scope targetScope,
		@Nonnull String targetType
	) {
		assertEquals(1, snapshot.bindings(id).size());
		final NestedBinding binding = assertInstanceOf(NestedBinding.class, snapshot.bindings(id).getFirst());
		assertEquals(ownerScope, binding.scope());
		assertEquals(Set.of(targetScope), binding.targetScopes());
		assertEquals(targetType, binding.targetEntityType());
		return binding;
	}

	/** Executes a plan once and returns the owner keys in ascending order. */
	@Nonnull
	private static List<Integer> keys(@Nonnull QueryPlan plan) {
		return plan.execute().getRecordData().stream()
			.map(EntityReference.class::cast).map(EntityReference::getPrimaryKey).sorted().toList();
	}

}
