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
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.ReferenceHaving;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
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
import io.evitadb.core.query.QueryPlanBuilder;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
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
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.query.require.QueryTelemetryContent.PLAN;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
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
	private static final String OWNER = "Owner";
	private static final String TARGET = "Target";
	private static final String GROUP = "TargetGroup";
	private static final String LABELS = "labels";
	private static final String SINGLE_LABELS = "singleLabels";
	private static final String LINKED = "linked";
	private static final String COMPOSITION_OWNER = "CompositionOwner";
	private static final String TEXTLESS_TARGET = "TextlessTarget";
	private static final TextMatchesOccurrenceDemand ACTIVE = TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS);

	/** Creates shared, single-owner and reflected partitions alongside scoped searchable fields. */
	@DataSet(DATA)
	void createDataSet(@Nonnull Evita evita) {
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(TARGET).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("size", Integer.class, attr -> attr.filterable())
				.updateVia(session);
			session.defineEntitySchema(GROUP).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("available", Boolean.class, attr -> attr.filterable())
				.updateVia(session);
			session.defineEntitySchema(TEXTLESS_TARGET).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.updateVia(session);
			session.defineEntitySchema(COMPOSITION_OWNER).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.withReferenceToEntity("composed", TEXTLESS_TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
				.updateVia(session);
			session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH, Locale.FRENCH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withReferenceToEntity(LABELS, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED).faceted()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.indexedWithComponentsInScope(ARCHIVED, ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.withGroupTypeRelatedToEntity(GROUP)
						.bucketedInScope(LIVE, "size",
							ExpressionFactory.parse("$reference.referencedEntity?.attributes['size'] ?? 0"),
							ExpressionFactory.parse("$reference.groupEntity?.attributes['available'] == true"))
						.withAttribute("note", String.class,
							attr -> attr.localized().searchableInScope(LIVE, ARCHIVED)))
				.withReferenceToEntity(SINGLE_LABELS, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY)
						.withAttribute("note", String.class, attr -> attr.localized().searchable()))
				.withReferenceToEntity(LINKED, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY))
				.updateVia(session);
			session.getEntitySchemaOrThrowException(TARGET).openForWrite()
				.withReflectedReferenceToEntity("owners", OWNER, LINKED).updateVia(session);
			for (int pk = 1; pk <= 12; pk++) {
				final String label = switch (pk) {
					case 1 -> "amber green copper";
					case 2 -> "green";
					default -> "amber green";
				};
				session.upsertEntity(session.createNewEntity(TARGET, pk)
					.setAttribute("name", Locale.ENGLISH, label)
					.setAttribute("size", pk * 10));
			}
			session.upsertEntity(session.createNewEntity(TARGET, 101).setScope(ARCHIVED)
				.setAttribute("name", Locale.ENGLISH, "copper").setAttribute("size", 1010));
			session.upsertEntity(session.createNewEntity(GROUP, 1)
				.setAttribute("name", Locale.ENGLISH, "silver").setAttribute("available", true));
			session.upsertEntity(session.createNewEntity(TEXTLESS_TARGET, 1)
				.setAttribute("name", Locale.ENGLISH, "plain"));
			session.upsertEntity(session.createNewEntity(COMPOSITION_OWNER, 1)
				.setAttribute("name", Locale.ENGLISH, "plain").setReference("composed", 1));
			final List<String> ownerTerms = List.of("onyx", "jade", "quartz", "opal");
			for (int pk = 1; pk <= 4; pk++) {
				final int target = pk <= 2 ? 1 : pk - 1;
				final String label = "amber green " + ownerTerms.get(pk - 1);
				final EntityBuilder owner = session.createNewEntity(OWNER, pk)
					.setScope(pk == 4 ? ARCHIVED : LIVE)
					.setAttribute("name", Locale.ENGLISH, label)
					.setReference(LABELS, target, row -> row.setGroup(GROUP, 1)
						.setAttribute("note", Locale.ENGLISH, label));
				if (pk == 1) {
					owner.setReference(SINGLE_LABELS, 1, row -> row.setAttribute("note", Locale.ENGLISH, "amber"));
					for (int linked = 1; linked <= 12; linked++) {
						owner.setReference(LINKED, linked);
					}
				}
				session.upsertEntity(owner);
			}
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
				final QueryPlanningContext context = context(evita, session, query, ACTIVE);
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
				evita, session, search(referenceHaving(SINGLE_LABELS, textMatches("amber "))), ACTIVE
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
				evita, session, search(referenceHaving(LABELS, textMatches("amber "))), ACTIVE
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
			final QueryPlanningContext context = context(evita, session, search(textMatches("the and of ")), ACTIVE);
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
			final QueryPlanningContext context = context(evita, session, query, ACTIVE);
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
			final QueryPlanningContext context = context(evita, session,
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

	/** The owner scope lacks a target index, so one empty formula covers the explicit target scopes. */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA)
	@DisplayName("Associates one empty formula with both target scopes when no starter index exists")
	void shouldAssociateNestedTextWhenNestedScopeIsEmpty(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final Query query = search(scope(ARCHIVED), or(entityPrimaryKeyInSet(4),
				referenceHaving(LABELS, groupHaving(scope(LIVE, ARCHIVED), textMatches("silver ")))));
			final QueryPlanningContext context = context(evita, session, query, ACTIVE);
			assertTrue(context.getGlobalEntityIndexIfExists(GROUP, ARCHIVED).isEmpty());
			final TextMatchesOccurrences snapshot = QueryPlanner.planQuery(context).getTextMatchesOccurrences();
			assertEquals(1, snapshot.bindings(0).size());
			final NestedBinding association = assertInstanceOf(NestedBinding.class, snapshot.bindings(0).getFirst());
			assertEquals(ARCHIVED, association.scope());
			assertEquals(GROUP, association.targetEntityType());
			assertEquals(Set.of(LIVE, ARCHIVED), association.targetScopes());
			assertSame(EmptyFormula.INSTANCE, association.formula());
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
			final QueryPlanningContext context = context(evita, session, query, ACTIVE);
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
			final QueryPlanningContext context = context(evita, session, query, ACTIVE);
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
				evita, session, search(referenceHaving(LABELS, entityHaving(textMatches("amber ")))), ACTIVE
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

	/** Re-enters the original path while varying the processed scope set in the text memo key. */
	@Test
	@UseDataSet(DATA)
	@DisplayName("Retains distinct preparations for one occurrence and scope")
	void shouldKeepDistinctFormulasWhenOneOccurrenceIsTranslatedInDifferentScopeSets(@Nonnull Evita evita) {
		evita.queryCatalog(CATALOG, session -> {
			final QueryPlanningContext context = context(
				evita, session, search(scope(LIVE, ARCHIVED), textMatches("amber ")), ACTIVE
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
			final QueryPlanningContext context = context(evita, session, search(textMatches("amber ")), ACTIVE);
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
				evita, session, search(textMatches("amber ", inAttribute("unknown"))), ACTIVE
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
			final QueryPlanningContext context = context(evita, session, search(textMatches("amber ")), ACTIVE);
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
				.bindFormulas(Map.of(LIVE, EmptyFormula.INSTANCE)));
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
			final QueryPlanningContext context = context(evita, session, query, ACTIVE);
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
			final QueryPlanningContext context = context(evita, session, search(textMatches("amber ")), ACTIVE);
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
			final RequireConstraint[] telemetry = {null, queryTelemetry(), queryTelemetry(PLAN)};
			for (final RequireConstraint require : telemetry) {
				final Query query = query(collection(OWNER),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("amber ")),
					require == null ? null : require(require));
				final QueryPlanningContext context = context(evita, session, query, null);
				assertNull(field(context, "textMatchesOccurrenceDemand"));
				assertEquals(require != null, context.getCurrentStep() != null);
				assertSame(TextMatchesOccurrences.EMPTY, QueryPlanner.planQuery(context).getTextMatchesOccurrences());
				assertSame(TextMatchesOccurrenceDemand.NONE, context.getTextMatchesOccurrenceDemand());
				assertNull(field(context, "textMatchesOccurrenceEnumeration"));
			}
		});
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
		return QueryPlanner.planQuery(context(evita, session, query, ACTIVE));
	}

	/** Creates the same root context and telemetry node as production. */
	@Nonnull
	private static QueryPlanningContext context(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nullable TextMatchesOccurrenceDemand demand
	) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(CATALOG);
		final EntityCollection collection = (EntityCollection) catalog
			.getCollectionForEntityOrThrowException(query.getCollection().getEntityType());
		final Map<EntityIndexKey, EntityIndex> indexes = field(collection, "indexes");
		final Map<Integer, EntityIndex> byPk = field(collection, "indexesByPrimaryKey");
		final EvitaSessionContract actualSession = Proxy.isProxyClass(session.getClass()) ?
			field(Proxy.getInvocationHandler(session), "evitaSession") : session;
		final EvitaRequest request = new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null);
		final QueryTelemetry telemetry = request.isQueryTelemetryRequested() ?
			QueryTelemetry.root(QueryPhase.OVERALL) : null;
		return demand == null ?
			new QueryPlanningContext(catalog, collection, actualSession, request, telemetry, indexes, byPk,
				NoCacheSupervisor.INSTANCE) :
			new QueryPlanningContext(catalog, collection, actualSession, request, telemetry, indexes, byPk,
				NoCacheSupervisor.INSTANCE, demand);
	}

	/** Configures a main-filter visitor over the real global indexes like the planner's default candidate. */
	@Nonnull
	private static FilterByVisitor visitor(@Nonnull QueryPlanningContext context) {
		final List<GlobalEntityIndex> indexes = context.getScopes().stream()
			.flatMap(scope -> context.getGlobalEntityIndexIfExists(context.getEntityType(), scope).stream()).toList();
		final TargetIndexes<GlobalEntityIndex> target = new TargetIndexes<>("global", GlobalEntityIndex.class, indexes);
		return new FilterByVisitor(context, List.of(target), target,
			new TextMatchesOccurrenceBinder(context.getFilterBy(), context.getTextMatchesOccurrenceEnumeration()));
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

	/** Reads existing private state without adding an accessor used exclusively by tests. */
	@SuppressWarnings("unchecked")
	private static <T> T field(@Nonnull Object instance, @Nonnull String name) {
		try {
			final Field field = instance.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return (T) field.get(instance);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}
}
