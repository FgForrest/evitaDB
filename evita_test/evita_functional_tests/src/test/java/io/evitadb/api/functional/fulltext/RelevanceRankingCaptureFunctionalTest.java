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
import io.evitadb.api.functional.fulltext.RankingProbe.SortInvocation;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.query.order.AttributeNatural;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.order.Segment;
import io.evitadb.api.query.order.Segments;
import io.evitadb.api.query.require.QueryTelemetryRequireConstraint;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.ExplainedEntity;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.LastOnPage;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenBy;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.OrderingRank;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.SourceWord;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextScore;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSource;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingEntity;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingOrdering;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.TextRank;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.*;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.entity.EntityPrimaryKeyRangeFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor.SourceIdentity;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CombinedScores;
import io.evitadb.core.query.algebra.fulltext.ScoredFilterFormula;
import io.evitadb.core.query.algebra.reference.ReferencedOwnerExistenceFormula;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.ReferenceTextPlaceKind;
import io.evitadb.core.query.filter.ReferencedFulltextPlace;
import io.evitadb.core.query.filter.translator.fulltext.SegmentPredicateOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.NestedBinding;
import io.evitadb.core.query.filter.translator.reference.HavingTranslatorHelper.GlobalIndexAndFormula;
import io.evitadb.core.query.indexSelection.IndexSelectionVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter;
import io.evitadb.core.query.sort.fulltext.NamedKeyRanking;
import io.evitadb.core.query.sort.fulltext.NamedKeySegmentOutcome;
import io.evitadb.core.query.sort.fulltext.OrderingInvocation;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrence;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.core.query.sort.fulltext.PagePlacement;
import io.evitadb.core.query.sort.fulltext.RankingCollector;
import io.evitadb.core.query.sort.fulltext.RelevanceTextSorter;
import io.evitadb.core.query.sort.fulltext.SegmentInvocation;
import io.evitadb.core.query.sort.fulltext.SegmentOccurrence;
import io.evitadb.core.query.sort.fulltext.SorterOrigin;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.primaryKey.sorter.AscendingPrimaryKeySorter;
import io.evitadb.core.query.sort.reference.sorter.PickFirstReferenceSorter;
import io.evitadb.core.query.sort.segment.sorter.SegmentSorter;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.IndexActivity;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.attribute.SortIndex;
import io.evitadb.index.attribute.SortIndex.ComparableArray;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.PlanPreference;
import io.evitadb.utils.RandomUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static io.evitadb.api.functional.fulltext.RankingProbe.readField;
import static io.evitadb.api.functional.fulltext.RankingProbe.substitute;
import static io.evitadb.api.functional.fulltext.RankingProbe.writeField;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.DebugMode.VERIFY_POSSIBLE_CACHING_TREES;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.IN_RESULT_OFF_PAGE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.LIMIT;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.NOT_ASSESSED;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.NOT_RECEIVED;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason.NOT_SORTABLE;
import static io.evitadb.api.requestResponse.schema.OrderBehaviour.NULLS_LAST;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.asciiFolding;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.lowercase;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.removeCharacters;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role.NEGATED;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence.Role.SEGMENT_PREDICATE;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.EXPLAINED_ENTITIES;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.OCCURRENCE_FORMULAS;
import static io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand.Output.RANKING;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.*;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.*;
import static io.evitadb.utils.PlanPreference.INDEX_SCAN;
import static io.evitadb.utils.PlanPreference.PREFETCH;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises ordering occurrence planning and ranked page capture through the production query planner and sorters. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(QUERY)
@Tag(ORDER)
@Tag(FULLTEXT)
@DisplayName("Relevance ranking capture")
class RelevanceRankingCaptureFunctionalTest implements EvitaTestSupport {
	private static final String DATASET = "relevanceRankingCapture";
	private static final TextMatchesOccurrenceDemand ACTIVE = TextMatchesOccurrenceDemand.of(RANKING);

	/**
	 * Creates the shared ranking fixtures and a reflected reference with many targets per owner.
	 *
	 * @param evita engine holding the shared dataset
	 */
	@DataSet(DATASET)
	void createDataSet(@Nonnull Evita evita) {
		FulltextRankingFixtures.defineRankingExplanation(evita, TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
				.updateVia(session);
			session.defineEntitySchema("SplitReferenceText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.withReferenceTo("r", "Tag", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED)
						.withAttribute("text", String.class, a -> a.localized().nullable()
							.searchable().analyzer("joined"))
						.withAttribute("alt", String.class, a -> a.localized().nullable().searchableInScope(ARCHIVED)))
				.updateVia(session);
			for (final int pk : new int[]{1, 2}) {
				session.upsertEntity(session.createNewEntity("SplitReferenceText", pk)
					.setAttribute("name", Locale.ENGLISH, "live")
					.setReference("r", pk, row -> row.setAttribute(
						"text", Locale.ENGLISH, pk == 1 ? "brightwinter" : "bright winter"
					)));
			}
			session.defineEntitySchema("LinkedTarget").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchable())
				.updateVia(session);
			session.defineEntitySchema("LinkedOwner").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchable())
				.withReferenceToEntity("linked", "LinkedTarget", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY))
				.updateVia(session);
			session.getEntitySchemaOrThrowException("LinkedTarget").openForWrite()
				.withReflectedReferenceToEntity("owners", "LinkedOwner", "linked").updateVia(session);
			final EntityBuilder owner = session.createNewEntity("LinkedOwner", 1)
				.setAttribute("name", Locale.ENGLISH, "amber");
			for (int pk = 1; pk <= 12; pk++) {
				session.upsertEntity(session.createNewEntity("LinkedTarget", pk)
					.setAttribute("name", Locale.ENGLISH, pk == 2 ? "green" : "amber green"));
				owner.setReference("linked", pk);
			}
			session.upsertEntity(owner);
			for (int pk = 2; pk <= 3; pk++) {
				session.upsertEntity(session.createNewEntity("LinkedOwner", pk)
					.setAttribute("name", Locale.ENGLISH, "amber"));
			}
			session.defineEntitySchema("WideKeys").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("WideKeys", 1)
				.setAttribute("name", Locale.ENGLISH, "quartz"));
			session.upsertEntity(session.createNewEntity("WideKeys", 3)
				.setAttribute("name", Locale.ENGLISH, "plain"));
			session.upsertEntity(session.createNewEntity("WideKeys", 65_537)
				.setAttribute("name", Locale.ENGLISH, "quartz cobalt"));
			session.defineEntitySchema("SignedTieText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attr -> attr.localized().searchable())
				.updateVia(session);
			for (final int pk : new int[]{-2, 2, 5}) {
				session.upsertEntity(session.createNewEntity("SignedTieText", pk)
					.setAttribute("text", Locale.ENGLISH, "quartz"));
			}
			session.defineEntitySchema("ScopedReferenceText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.withReferenceTo("r", "Tag", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED)
						.withAttribute("text", String.class, attr -> attr.localized().nullable()
							.searchableInScope(LIVE, ARCHIVED)))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("ScopedReferenceText", 1)
				.setAttribute("name", Locale.ENGLISH, "live")
				.setReference("r", 1, row -> row.setAttribute("text", Locale.ENGLISH, "quartz")));
			session.upsertEntity(session.createNewEntity("ScopedReferenceText", 2).setScope(ARCHIVED)
				.setAttribute("name", Locale.ENGLISH, "archived").setReference("r", 1));
			session.defineEntitySchema("ScopedMappedText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.withReferenceToEntity("r", "ItemBlock", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(LIVE, ARCHIVED)
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY)
						.withAttribute("text", String.class, attr -> attr.localized().nullable().searchable()))
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("ScopedMappedText", 1)
				.setAttribute("name", Locale.ENGLISH, "live")
				.setReference("r", 104, row -> row.setAttribute("text", Locale.ENGLISH, "quartz")));
			session.upsertEntity(session.createNewEntity("ScopedMappedText", 2).setScope(ARCHIVED)
				.setAttribute("name", Locale.ENGLISH, "archived").setReference("r", 104));
			session.defineEntitySchema("SegmentedText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attr -> attr.localized().searchable())
				.withAttribute("code", String.class, attr -> attr.filterableInScope(LIVE, ARCHIVED)
					.sortableInScope(LIVE, ARCHIVED))
				.withAttribute("score", Integer.class, attr -> attr.nullable().filterable().sortable())
				.updateVia(session);
			for (int pk = 1; pk <= 6; pk++) {
				final EntityBuilder entity = session.createNewEntity("SegmentedText", pk)
					.setAttribute("text", Locale.ENGLISH, "quartz ".repeat(7 - pk) + "plain ".repeat(pk - 1))
					.setAttribute("code", Character.toString('A' + pk - 1));
				if (pk >= 2 && pk <= 4) {
					entity.setAttribute("score", (pk - 1) * 10);
				}
				session.upsertEntity(entity);
			}
			session.upsertEntity(session.createNewEntity("SegmentedText", 7).setScope(ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, "quartz").setAttribute("code", "G"));
			session.defineEntitySchema("TypoText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attr -> attr.localized().searchable())
				.updateVia(session);
			for (int pk = 1; pk <= 5; pk++) {
				session.upsertEntity(session.createNewEntity("TypoText", pk)
					.setAttribute("text", Locale.ENGLISH, "blackberry"));
			}
			session.upsertEntity(session.createNewEntity("TypoText", 9)
				.setAttribute("text", Locale.ENGLISH, "blackbarry"));
			session.defineEntitySchema("IndexedSortText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("code", String.class, attr -> attr.filterableInScope(LIVE, ARCHIVED)
					.sortableInScope(LIVE, ARCHIVED))
				.withAttribute("label", String.class, attr -> attr.localized().sortable())
				.withAttribute("folded", String.class, attr -> attr.sortable().normalized(lowercase(), asciiFolding()))
				.withAttribute("released", OffsetDateTime.class, attr -> attr.sortable())
				.withAttribute("byteRank", Byte.class, attr -> attr.sortable())
				.withAttribute("shortRank", Short.class, attr -> attr.sortable())
				.withAttribute("integerRank", Integer.class, attr -> attr.sortable())
				.withAttribute("longRank", Long.class, attr -> attr.sortable())
				.withAttribute("booleanRank", Boolean.class, attr -> attr.sortable())
				.withAttribute("characterRank", Character.class, attr -> attr.sortable())
				.withAttribute("dateRank", LocalDate.class, attr -> attr.sortable())
				.withAttribute("uuidRank", UUID.class, attr -> attr.sortable())
				.withAttribute("decimalRank", BigDecimal.class, attr -> attr.sortable().indexDecimalPlaces(2))
				.withAttribute("currencyRank", Currency.class, attr -> attr.sortable())
				.withAttribute("rankKey", String.class)
				.withSortableAttributeCompound("codeAndReleased", new AttributeElement[]{
					new AttributeElement("code", ASC, NULLS_LAST),
					new AttributeElement("released", ASC, NULLS_LAST)
				})
				.withReferenceToEntity("indexedSortTextTag", "LinkedTarget", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.withAttribute("code", String.class, attr -> attr.sortable()))
				.updateVia(session);
			// A historical name clash can still enter the catalog through schema mutation replay.
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
			catalog.applyMutation(
				evita,
				new ModifyEntitySchemaMutation(
					"IndexedSortText",
					new CreateSortableAttributeCompoundSchemaMutation(
						"rankKey", null, null, new Scope[]{LIVE},
						new AttributeElement("code", ASC, NULLS_LAST),
						new AttributeElement("released", ASC, NULLS_LAST)
					)
				)
			);
			final String[] codes = {"C", "A", "F", "E", "B", "D"};
			final String[] currencies = {"CHF", "CZK", "EUR", "GBP", "PLN", "USD"};
			for (int pk = 1; pk <= codes.length; pk++) {
				final int key = pk;
				// every typed rank orders the entities as `code` does
				final int rank = codes[pk - 1].charAt(0) - 'A';
				session.upsertEntity(session.createNewEntity("IndexedSortText", pk).setScope(pk <= 4 ? LIVE : ARCHIVED)
					.setAttribute("text", Locale.ENGLISH, "quartz ".repeat(7 - pk) + "plain ".repeat(pk - 1))
					.setAttribute("code", codes[pk - 1])
					.setAttribute("label", Locale.ENGLISH, "Étiquette " + pk)
					.setAttribute("folded", "ÁlBuM " + pk)
					.setAttribute("released", OffsetDateTime.parse("2026-01-01T10:00:00+02:00").plusDays(pk))
					.setAttribute("byteRank", (byte) rank)
					.setAttribute("shortRank", (short) (rank * 100))
					.setAttribute("integerRank", rank * 10_000)
					.setAttribute("longRank", rank * 10_000_000_000L)
					.setAttribute("booleanRank", rank % 2 == 0)
					.setAttribute("characterRank", (char) ('a' + rank))
					.setAttribute("dateRank", LocalDate.of(2026, 1, 1).plusDays(rank))
					.setAttribute("uuidRank", new UUID(rank, rank))
					.setAttribute("decimalRank", BigDecimal.valueOf(rank, 2))
					.setAttribute("currencyRank", Currency.getInstance(currencies[rank]))
					.setAttribute("rankKey", "Rank " + pk)
					.setReference("indexedSortTextTag", 1, row -> row.setAttribute("code", "Ref " + key)));
			}
		});
	}

	/** Checks stored sort keys against the placing sorter and the index of the entity's scope. */
	@Nested
	@DisplayName("Compared attribute values on ranked pages")
	class ComparedAttributeValues {

		/** A later segment exposes only the sort keys of the page range it placed. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports descending index keys for the range placed by an attribute segment")
		void shouldReportComparedValuesWhenAttributeSegmentPlacesEntities(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(segments(
					segment(orderBy(relevanceText()), limit(2)), segment(orderBy(attributeNatural("code", DESC)))
				)), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<PagePlacement> placements = placementCollector(plan).getPlacements();
				assertEquals(2, placements.size());
				assertEquals(1, placements.getLast().segment());
				assertEquals(2, placements.getLast().from());
				assertEquals(4, placements.getLast().to());
				assertArrayEquals(new Serializable[2], placements.getFirst().sorter().findAttributeValues(
					Arrays.copyOfRange(plan.getPrimaryKeys(), 0, 2), context.getSchema()
				));
				assertArrayEquals(new Serializable[]{"F", "E"}, assertAttributeSortKeys(
					context, plan, placements.getLast(), "code", null
				));
			});
		}

		/**
		 * Both scope indexes contribute to one merged placement. Keys requested in page order already reach each
		 * provider in its own order, so the reversed page also checks keys that arrive against it.
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reads the two scope providers for a merged attribute order in both directions")
		void shouldReadEachEntityScopeProviderWhenBothScopesAreSorted(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final OrderDirection direction : OrderDirection.values()) {
					final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("code", direction)),
						LIVE, ARCHIVED);
					assertRankingDemandParity(evita, session, query);
					final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
					final QueryPlan plan = QueryPlanner.planQuery(context);
					final PagePlacement placement = placementCollector(plan).getPlacements().getFirst();
					assertArrayEquals(
						direction == ASC ? new int[]{2, 5, 1, 6, 4, 3} : new int[]{3, 4, 6, 1, 5, 2},
						plan.getPrimaryKeys()
					);
					assertEquals(0, placement.from());
					assertEquals(6, placement.to());
					final SortedRecordsProvider[] providers = readField(
						PreSortedRecordsSorter.class, placement.sorter().sorter(), "memoizedSortedRecordsProviders"
					);
					assertEquals(2, providers.length);
					final Serializable[] values = assertAttributeSortKeys(context, plan, placement, "code", null);
					final int[] reversedKeys = new int[values.length];
					final Serializable[] reversedValues = new Serializable[values.length];
					for (int i = 0; i < values.length; i++) {
						reversedKeys[i] = plan.getPrimaryKeys()[values.length - 1 - i];
						reversedValues[i] = values[values.length - 1 - i];
					}
					assertArrayEquals(reversedValues,
						placement.sorter().findAttributeValues(reversedKeys, context.getSchema()));
				}
			});
		}

		/** Localized strings are read through the English sort index. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports the English sort keys for a localized attribute")
		void shouldReportLocalizedSortKeyWhenAttributeIsLocalized(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("label")), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final PagePlacement placement = placementCollector(plan).getPlacements().getFirst();
				assertEquals(4, placement.to() - placement.from());
				assertAttributeSortKeys(context, plan, placement, "label", Locale.ENGLISH);
			});
		}

		/** The declared normalizer changes the stored key for every fixture string. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports declared normalization output for mixed-case accented strings")
		void shouldReportNormalizedSortKeyRatherThanEntityValue(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("folded")), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final PagePlacement placement = placementCollector(plan).getPlacements().getFirst();
				assertEquals(4, placement.to() - placement.from());
				final Serializable[] values = assertAttributeSortKeys(context, plan, placement, "folded", null);
				for (int i = 0; i < values.length; i++) {
					final int key = plan.getPrimaryKeys()[placement.from() + i];
					final Serializable entityValue = session
						.getEntity("IndexedSortText", key, attributeContent("folded"))
						.orElseThrow().getAttribute("folded");
					assertNotEquals(entityValue, values[i]);
				}
			});
		}

		/** The stored key of every accepted non-String type is the entity's own value. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports the entity values for every accepted non-String attribute type")
		void shouldReportStoredKeyWhenAttributeHasAnAcceptedPlainType(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Map<String, Class<?>> accepted = Map.of(
					"byteRank", Byte.class, "shortRank", Short.class, "integerRank", Integer.class,
					"longRank", Long.class, "booleanRank", Boolean.class, "characterRank", Character.class,
					"dateRank", LocalDate.class, "uuidRank", UUID.class
				);
				for (final Map.Entry<String, Class<?>> attribute : accepted.entrySet()) {
					final String name = attribute.getKey();
					final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural(name)), LIVE);
					assertRankingDemandParity(evita, session, query);
					final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
					assertEquals(attribute.getValue(),
						context.getSchema().getAttribute(name).orElseThrow().getPlainType());
					final QueryPlan plan = QueryPlanner.planQuery(context);
					final PagePlacement placement = placementCollector(plan).getPlacements().getFirst();
					assertEquals(4, placement.to() - placement.from(), name);
					final Serializable[] values = assertAttributeSortKeys(context, plan, placement, name, null);
					for (int i = 0; i < values.length; i++) {
						final int key = plan.getPrimaryKeys()[placement.from() + i];
						final Serializable entityValue = session
							.getEntity("IndexedSortText", key, attributeContent(name))
							.orElseThrow().getAttribute(name);
						assertEquals(entityValue, values[i], name + " of entity " + key);
					}
				}
			});
		}

		/**
		 * Scaled decimals, normalized temporal types, wrapped currencies and compounds yield empty value slots despite
		 * placing entities.
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Omits values from scaled, normalized and wrapped attribute types and from sortable compounds")
		void shouldReportNoValueWhenDeclaredTypeIsOutsideTheContract(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final String name : List.of("decimalRank", "released", "currencyRank", "codeAndReleased")) {
					final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural(name)), LIVE);
					assertRankingDemandParity(evita, session, query);
					final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
					final QueryPlan plan = QueryPlanner.planQuery(context);
					final List<PagePlacement> placements = placementCollector(plan).getPlacements();
					assertEquals(1, placements.size());
					final SorterOrigin origin = placements.getFirst().sorter();
					assertEquals(attributeNatural(name), origin.origin());
					final PreSortedRecordsSorter sorter =
						assertInstanceOf(PreSortedRecordsSorter.class, origin.sorter());
					assertEquals(4, plan.getPrimaryKeys().length);
					// the resolved sorter holds a raw key for every entity, which the value contract withholds
					assertTrue(Arrays.stream(sorter.findSortValues(plan.getPrimaryKeys())).allMatch(Objects::nonNull),
						name);
					assertArrayEquals(new Serializable[4],
						origin.findAttributeValues(plan.getPrimaryKeys(), context.getSchema()), name);
				}
			});
		}

		/** A resolved indexed attribute order must name an attribute or compound in the entity schema. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Rejects an undeclared attribute on a resolved index sorter")
		void shouldRejectUndeclaredAttributeOnResolvedIndexSorter(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("code")), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final SorterOrigin origin = placementCollector(plan).getPlacements().getFirst().sorter();
				final int[] pageKeys = plan.getPrimaryKeys();
				final EntitySchemaContract schema = context.getSchema();
				assertTrue(Arrays.stream(origin.findAttributeValues(pageKeys, schema)).allMatch(Objects::nonNull));
				assertFalse(schema.getAttribute("missing").isPresent());
				final SorterOrigin primaryKey =
					new SorterOrigin(origin.sorter(), entityPrimaryKeyNatural(ASC), null, null);
				assertArrayEquals(new Serializable[pageKeys.length], primaryKey.findAttributeValues(pageKeys, schema));
				final SorterOrigin missing = new SorterOrigin(origin.sorter(), attributeNatural("missing"), null, null);
				assertEquals("Indexed sorter for attribute missing has no attribute in entity schema IndexedSortText.",
					assertThrows(GenericEvitaInternalError.class,
						() -> missing.findAttributeValues(pageKeys, schema)).getMessage());
			});
		}

		/** A replayed legacy compound takes precedence over a same-named attribute. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Omits values when a sortable compound takes precedence over a same-named String attribute")
		void shouldReportNoValueWhenCompoundSharesAnAttributeName(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("rankKey")), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final EntitySchemaContract schema = context.getSchema();
				assertEquals(String.class, schema.getAttribute("rankKey").orElseThrow().getPlainType());
				final SortableAttributeCompoundSchemaContract compound =
					schema.getSortableAttributeCompound("rankKey").orElseThrow();
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<PagePlacement> placements = placementCollector(plan).getPlacements();
				assertEquals(1, placements.size());
				final PagePlacement placement = placements.getFirst();
				assertEquals(attributeNatural("rankKey"), placement.sorter().origin());
				assertInstanceOf(PreSortedRecordsSorter.class, placement.sorter().sorter());
				assertEquals(0, placement.from());
				assertEquals(4, placement.to());
				final int[] pageKeys = plan.getPrimaryKeys();
				assertArrayEquals(new int[]{2, 1, 4, 3}, pageKeys);
				final SortIndex index = context.getGlobalEntityIndexIfExists(LIVE).orElseThrow()
					.getSortIndex(schema, null, compound, null);
				assertNotNull(index);
				for (final int key : pageKeys) {
					assertInstanceOf(ComparableArray.class, index.getValueOfRecord(key).orElseThrow());
				}
				assertArrayEquals(new Serializable[4], placement.sorter().findAttributeValues(pageKeys, schema));
			});
		}

		/** A reference attribute can have the same name as an entity attribute. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Omits inline reference attribute values even when the entity declares the same attribute name")
		void shouldReportNoValueWhenAttributeOrderSitsUnderReference(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN,
					orderBy(referenceProperty("indexedSortTextTag", attributeNatural("code"))), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<PagePlacement> placements = placementCollector(plan).getPlacements();
				assertEquals(1, placements.size());
				final SorterOrigin origin = placements.getFirst().sorter();
				assertEquals(attributeNatural("code"), origin.origin());
				assertEquals("indexedSortTextTag", origin.referenceName());
				assertInstanceOf(PickFirstReferenceSorter.class, origin.sorter());
				assertArrayEquals(new int[]{1, 2, 3, 4}, plan.getPrimaryKeys());
				assertTrue(context.getSchema().getAttribute("code").isPresent());
				assertArrayEquals(new Serializable[4],
					origin.findAttributeValues(plan.getPrimaryKeys(), context.getSchema()));
			});
		}

		/** On the prefetched route only the body sorter places keys and its index twin remains unresolved. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Omits values on the prefetched route and leaves the index twin unresolved")
		void shouldReportNoValueOnThePrefetchRoute(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(PREFETCH, orderBy(attributeNatural("code")), LIVE);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<QueryExecutionContext> observed = new ArrayList<>();
				observeSegmentExecution(plan, observed);
				plan.execute();
				assertNotNull(observed.getFirst().getPrefetchedEntities());
				final List<PagePlacement> placements = observed.getFirst().getRankingCollector().getPlacements();
				assertEquals(1, placements.size());
				final SorterOrigin origin = placements.getFirst().sorter();
				assertInstanceOf(PrefetchedRecordsSorter.class, origin.sorter());
				final int[] pageKeys = plan.getPrimaryKeys();
				assertArrayEquals(new int[]{2, 1, 4, 3}, pageKeys);
				assertArrayEquals(new Serializable[4], origin.findAttributeValues(pageKeys, context.getSchema()));
				final PreSortedRecordsSorter indexTwin = assertInstanceOf(
					PreSortedRecordsSorter.class, plan.getSorterOrigins().get(1).sorter()
				);
				assertArrayEquals(new Serializable[4], indexTwin.findSortValues(pageKeys));
				assertNull(readField(PreSortedRecordsSorter.class, indexTwin, "memoizedSortedRecordsProviders"));
			});
		}

		/** Reading the shared cursors leaves the same plan reusable. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Preserves page keys and stored values when the same plan executes again")
		void shouldSortAlikeAfterValuesAreRead(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = attributeValueQuery(INDEX_SCAN, orderBy(attributeNatural("code", ASC)),
					LIVE, ARCHIVED);
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<QueryExecutionContext> observed = new ArrayList<>();
				observeSegmentExecution(plan, observed);
				plan.execute();
				final int[] firstPage = plan.getPrimaryKeys().clone();
				final PagePlacement firstPlacement = observed.getFirst().getRankingCollector()
					.getPlacements().getFirst();
				final Serializable[] firstValues = assertAttributeSortKeys(context, plan, firstPlacement, "code", null);
				plan.execute();
				assertEquals(2, observed.size());
				assertArrayEquals(firstPage, plan.getPrimaryKeys());
				final PagePlacement secondPlacement = observed.getLast().getRankingCollector()
					.getPlacements().getFirst();
				assertArrayEquals(firstValues, assertAttributeSortKeys(context, plan, secondPlacement, "code", null));
			});
		}
	}

	/**
	 * Builds a query over the shared values fixture with an explicit execution route.
	 *
	 * @param preference index or prefetch route
	 * @param ordering ordering under test
	 * @param scopes scopes included in the query
	 * @return the query over matching text and the requested scopes
	 */
	@Nonnull
	private static Query attributeValueQuery(
		@Nonnull PlanPreference preference, @Nonnull OrderBy ordering, @Nonnull Scope... scopes
	) {
		return query(collection("IndexedSortText"),
			filterBy(preference.filter(new int[]{1, 2, 3, 4}, scope(scopes), entityLocaleEquals(Locale.ENGLISH),
				textMatches("quartz "))),
			ordering, require(preference.debug()));
	}

	/**
	 * Compares the reported keys with the global sort indexes in the fixture entities' scopes.
	 *
	 * @param context planning context holding the schema and scope indexes
	 * @param plan executed plan holding the page keys
	 * @param placement range placed by the attribute order
	 * @param name attribute being sorted
	 * @param locale locale of the sort index, or null for a global attribute
	 * @return reported keys in placement order
	 */
	@Nonnull
	private static Serializable[] assertAttributeSortKeys(
		@Nonnull QueryPlanningContext context, @Nonnull QueryPlan plan, @Nonnull PagePlacement placement,
		@Nonnull String name, @Nullable Locale locale
	) {
		final SorterOrigin origin = placement.sorter();
		assertEquals(name, assertInstanceOf(AttributeNatural.class, origin.origin()).getAttributeName());
		assertInstanceOf(PreSortedRecordsSorter.class, origin.sorter());
		final EntitySchemaContract schema = context.getSchema();
		final AttributeSchemaContract attribute = schema.getAttribute(name).orElseThrow();
		final int[] keys = Arrays.copyOfRange(plan.getPrimaryKeys(), placement.from(), placement.to());
		final Serializable[] values = origin.findAttributeValues(keys, schema);
		assertEquals(keys.length, values.length);
		for (int i = 0; i < keys.length; i++) {
			final int key = keys[i];
			final SortIndex index = context.getGlobalEntityIndexIfExists(key <= 4 ? LIVE : ARCHIVED)
				.orElseThrow().getSortIndex(null, attribute, locale);
			assertNotNull(index);
			assertEquals(index.getValueOfRecord(key).orElseThrow(), values[i], "Sort key for entity " + key);
		}
		return values;
	}

	/** Verifies positional sorter origins and the page ranges produced by real executions. */
	@Nested
	@DisplayName("Segment rows and page placements")
	class SegmentPlacementCapture {

		/** A single constraint can produce two physically distinct sorters. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Aligns relevance, both attribute sorters and both defaults with the planned list")
		void shouldAlignSorterOriginsWithThePlannedSorters(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RelevanceText relevance = relevanceText();
				final OrderConstraint code = attributeNatural("code", DESC);
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(relevance, code));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				assertPlannedSorterOrigins(plan);
				final List<SorterOrigin> origins = plan.getSorterOrigins();
				assertEquals(5, origins.size());
				assertSame(relevance, origins.get(0).origin());
				assertEquals(0, origins.get(0).ordering());
				assertSame(code, origins.get(1).origin());
				assertSame(code, origins.get(2).origin());
				assertInstanceOf(PrefetchedRecordsSorter.class, origins.get(1).sorter());
				assertInstanceOf(PreSortedRecordsSorter.class, origins.get(2).sorter());
				assertNull(origins.get(3).origin());
				assertNull(origins.get(4).origin());
			});
		}

		/** Numbering follows the document even when a scope wraps one segments container. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Publishes numbered segments with their constraint paths and embedded sorters")
		void shouldNumberSegmentOccurrencesAcrossContainersWithTheirSorters(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Segment[] segments = {
					segment(orderBy(relevanceText()), limit(1)),
					segment(orderBy(attributeNatural("code", DESC)), limit(1)),
					segment(orderBy(attributeNatural("code", ASC)), limit(1)),
					segment(orderBy(entityPrimaryKeyNatural(DESC)))
				};
				final Segments first = segments(segments[0], segments[1]);
				final Segments second = segments(segments[2], segments[3]);
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(),
					orderBy(first, inScope(LIVE, second)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				assertPlannedSorterOrigins(plan);
				final List<SegmentOccurrence> occurrences = plan.getSegmentOccurrences();
				final int[][] paths = {{0, 0}, {0, 1}, {1, 0, 0}, {1, 0, 1}};
				assertEquals(segments.length, occurrences.size());
				for (int i = 0; i < segments.length; i++) {
					final SegmentOccurrence occurrence = occurrences.get(i);
					assertEquals(i, occurrence.ordinal());
					assertArrayEquals(paths[i], occurrence.positions());
					final int[] path = paths[i].clone();
					final SegmentOccurrence copy = new SegmentOccurrence(i, path, occurrence.segment(),
						occurrence.sorter(), occurrence.sorters());
					path[0] = -1;
					copy.positions()[0] = -1;
					assertEquals(occurrence, copy);
					assertEquals(occurrence.hashCode(), copy.hashCode());
					assertTrue(copy.toString().contains("positions=" + Arrays.toString(paths[i])));
					assertSame(segments[i], occurrence.segment());
					assertSame(plan.getSorterOrigins().get(i).sorter(), occurrence.sorter());
					assertSame(i < 2 ? first : second, plan.getSorterOrigins().get(i).origin());
					final List<Sorter> embedded =
						readField(SegmentSorter.class, occurrence.sorter(), "embeddedSorters");
					assertEquals(embedded.size(), occurrence.sorters().size());
					for (int j = 0; j < embedded.size(); j++) {
						assertSame(embedded.get(j), occurrence.sorters().get(j).sorter());
						assertSame(segments[i].getOrderBy().getChildren()[0], occurrence.sorters().get(j).origin());
					}
				}
			});
		}

		/** An identical sorter object can appear at several positions with different origins. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Attributes each occurrence of the ascending primary-key singleton separately")
		void shouldKeepOriginsPositionalWhenSingletonSortersRepeat(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderConstraint first = entityPrimaryKeyNatural(ASC);
				final OrderConstraint second = entityPrimaryKeyNatural(ASC);
				assertNotSame(first, second);
				final Query query = query(collection("SegmentedText"), orderBy(segments(
					segment(orderBy(first), limit(1)), segment(orderBy(second), limit(1))
				)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final SorterOrigin firstOrigin = plan.getSegmentOccurrences().get(0).sorters().getFirst();
				final SorterOrigin secondOrigin = plan.getSegmentOccurrences().get(1).sorters().getFirst();
				final SorterOrigin defaultOrigin = plan.getSorterOrigins().get(2);
				assertSame(AscendingPrimaryKeySorter.INSTANCE, firstOrigin.sorter());
				assertSame(firstOrigin.sorter(), secondOrigin.sorter());
				assertSame(NoSorter.INSTANCE, defaultOrigin.sorter());
				assertSame(first, firstOrigin.origin());
				assertSame(second, secondOrigin.origin());
				assertNull(defaultOrigin.origin());
			});
		}

		/** Pick-first child sorters enter the enclosing deque through the reference domain. */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Records pick-first reference children and treats inline segments as top-level sorters")
		void shouldRecordReferenceOriginsWhenPickFirstOrderingSharesTheDeque(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderConstraint descending = entityPrimaryKeyNatural(DESC);
				final Segments inline = segments(segment(orderBy(entityPrimaryKeyNatural(ASC)), limit(1)),
					segment(orderBy(entityPrimaryKeyNatural(ASC))));
				final RelevanceText relevance = relevanceText();
				for (final OrderConstraint referenceChild : List.of(descending, inline)) {
					final Query query = query(collection("Item"),
						filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
						orderBy(referenceProperty("r", referenceChild), relevance));
					assertRankingDemandParity(evita, session, query);
					final QueryPlan plan = rankingPlan(evita, session, query);
					assertPlannedSorterOrigins(plan);
					assertTrue(plan.getSegmentOccurrences().isEmpty());
					final List<SorterOrigin> origins = plan.getSorterOrigins();
					assertEquals(5, origins.size());
					for (int i = 0; i < 2; i++) {
						assertSame(referenceChild, origins.get(i).origin());
						assertEquals("r", origins.get(i).referenceName());
						assertNull(origins.get(i).ordering());
					}
					assertSame(relevance, origins.get(2).origin());
					assertNull(origins.get(2).referenceName());
					assertEquals(0, origins.get(2).ordering());
					final RankingCollector collector = placementCollector(plan);
					if (referenceChild == inline) {
						for (int i = 0; i < 2; i++) {
							assertInstanceOf(SegmentSorter.class, origins.get(i).sorter());
							assertEquals(-1, collector.segmentOf(origins.get(i).sorter()));
						}
						final List<PagePlacement> placements = collector.getPlacements();
						assertSame(origins.getFirst(), placements.getFirst().sorter());
						assertEquals(1, placements.getFirst().to());
						assertTrue(placements.stream().allMatch(placement -> placement.segment() == null));
					}
				}
			});
		}

		/** The translator wraps the narrowed ordering itself; the `inScope` container emits no sorter of its own. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Records the scope wrapper of a narrowed top-level ordering under the ordering it wraps")
		void shouldRecordScopeWrapperWhenTopLevelOrderingIsNarrowed(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderConstraint descending = entityPrimaryKeyNatural(DESC);
				final Query query = query(collection("SegmentedText"), filterBy(scope(LIVE, ARCHIVED)),
					orderBy(inScope(LIVE, descending)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				assertPlannedSorterOrigins(plan);
				final SorterOrigin narrowed = plan.getSorterOrigins().getFirst();
				assertInstanceOf(ScopedSorter.class, narrowed.sorter());
				assertSame(descending, narrowed.origin());
				assertNull(narrowed.referenceName());
				assertEquals(new PagePlacement(0, 6, null, narrowed, 1, 1, null),
					placementCollector(plan).getPlacements().getFirst());
				assertArrayEquals(new int[]{6, 5, 4, 3, 2, 1, 7}, plan.getPrimaryKeys());
			});
		}

		/** The visitor wraps each pick-first child sorter and publishes the wrapper, not the translator's sorter. */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Records the scope wrappers of narrowed pick-first reference sorters with their reference")
		void shouldRecordScopeWrapperWhenReferenceOrderingIsNarrowed(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderConstraint descending = entityPrimaryKeyNatural(DESC);
				final Query query = query(collection("ScopedMappedText"), filterBy(scope(LIVE, ARCHIVED)),
					orderBy(inScope(LIVE, referenceProperty("r", descending))));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				assertPlannedSorterOrigins(plan);
				final List<SorterOrigin> origins = plan.getSorterOrigins();
				for (int i = 0; i < 2; i++) {
					assertInstanceOf(ScopedSorter.class, origins.get(i).sorter());
					assertSame(descending, origins.get(i).origin());
					assertEquals("r", origins.get(i).referenceName());
				}
			});
		}

		/** The first segment reaches its limit and the second consumes the remaining four keys. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Captures complete rows for the relevance and attribute segments")
		void shouldCaptureSegmentRowsWhenRelevanceSegmentPrecedesAttributeSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final RankingCollector collector = placementCollector(plan);
				assertSegmentTake(collector.getSegmentInvocation(0), 2, 0, 1, true);
				assertSegmentTake(collector.getSegmentInvocation(1), 4, 0, 3, true);
				assertArrayEquals(new int[]{1, 2, 6, 5, 4, 3}, plan.getPrimaryKeys());
			});
		}

		/** Ranges identify the relevance sorter and the actual index-backed attribute sorter. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Tiles the page with the relevance and index-backed attribute placements")
		void shouldPlaceEveryPageEntityOnceWithItsSegmentAndSorter(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final RankingCollector collector = placementCollector(plan);
				final List<SegmentOccurrence> segments = plan.getSegmentOccurrences();
				final SorterOrigin relevance = segments.get(0).sorters().getFirst();
				final SorterOrigin code = segments.get(1).sorters().get(1);
				assertEquals(0, relevance.ordering());
				assertInstanceOf(PreSortedRecordsSorter.class, code.sorter());
				assertEquals(List.of(
					new PagePlacement(0, 2, 0, relevance, 1, 1, 1),
					new PagePlacement(2, 6, 1, code, 3, 1, 1)
				), collector.getPlacements());
				assertArrayEquals(Arrays.copyOfRange(plan.getPrimaryKeys(), 0, 2),
					collector.getInvocations().getFirst().keys());
			});
		}

		/** One key fills the page before the first segment's limit. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports a count to date when the page fills before the segment limit")
		void shouldReportCountToDateWhenPageEndsInsideSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 1)));
				assertRankingDemandParity(evita, session, query);
				final RankingCollector collector = placementCollector(rankingPlan(evita, session, query));
				assertSegmentTake(collector.getSegmentInvocation(0), 1, 0, 1, false);
				assertNull(collector.getSegmentInvocation(1));
			});
		}

		/** The page and the segment can end on the same key. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports a final take when the page ends exactly at the segment limit")
		void shouldReportCompleteSegmentWhenPageEndsAtItsLimit(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 2)));
				assertRankingDemandParity(evita, session, query);
				final RankingCollector collector = placementCollector(rankingPlan(evita, session, query));
				assertSegmentTake(collector.getSegmentInvocation(0), 2, 0, 1, true);
				assertNull(collector.getSegmentInvocation(1));
			});
		}

		/** Skipping the first segment and one attribute value preserves all three position axes. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Continues global, segment and sorter positions across the offset")
		void shouldContinuePositionsWhenPageStartsInsideLaterSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(strip(3, 2)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final RankingCollector collector = placementCollector(plan);
				assertSegmentTake(collector.getSegmentInvocation(0), 0, 2, 1, true);
				assertSegmentTake(collector.getSegmentInvocation(1), 2, 1, 3, false);
				final SorterOrigin code = plan.getSegmentOccurrences().get(1).sorters().get(1);
				assertEquals(List.of(new PagePlacement(0, 2, 1, code, 4, 2, 2)), collector.getPlacements());
				assertArrayEquals(new int[]{5, 4}, plan.getPrimaryKeys());
			});
		}

		/** A reached empty row exists for both empty-segment exits. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Distinguishes both reached empty exits from segments behind a full page")
		void shouldTellReachedEmptySegmentFromUnreachedOne(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy text = segmentedTextFilter();
				for (final boolean hasText : new boolean[]{true, false}) {
					final Query query = query(collection("SegmentedText"), hasText ? text : null,
						orderBy(segments(
							hasText ? segment(entityHaving(entityPrimaryKeyInSet(999)), orderBy(relevanceText())) :
								segment(orderBy(relevanceText())),
							segment(orderBy(entityPrimaryKeyNatural(ASC))),
							segment(orderBy(entityPrimaryKeyNatural(DESC)))
						)), require(page(1, 1)));
					assertRankingDemandParity(evita, session, query);
					final RankingCollector collector = placementCollector(rankingPlan(evita, session, query));
					final SegmentInvocation empty = collector.getSegmentInvocation(0);
					assertSegmentTake(empty, 0, 0, null, true);
					assertTrue(empty.sorters().isEmpty());
					assertEquals(hasText ? NO_CANDIDATES : NO_TEXT_SOURCE, collector.getStatus(0));
					assertNull(collector.getSegmentInvocation(2));
				}
			});
		}

		/** Numbered segment rows are available without any relevance ordering. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Captures a filtered attribute segment and a primary-key segment without text ordering")
		void shouldCaptureSegmentsWhenOrderingHasNoText(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), orderBy(segments(
					segment(entityHaving(attributeGreaterThan("score", 10)), orderBy(attributeNatural("score", DESC)),
						limit(2)),
					segment(orderBy(entityPrimaryKeyNatural(ASC)))
				)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final RankingCollector collector = placementCollector(plan);
				assertSame(List.of(), plan.getOrderingOccurrences());
				assertSegmentTake(collector.getSegmentInvocation(0), 2, 0, 1, true);
				assertSegmentTake(collector.getSegmentInvocation(1), 4, 0, 3, true);
				assertArrayEquals(new int[]{4, 3, 1, 2, 5, 6}, plan.getPrimaryKeys());
				assertEquals(List.of(
					new PagePlacement(0, 2, 0, plan.getSegmentOccurrences().get(0).sorters().get(1), 1, 1, 1),
					new PagePlacement(2, 6, 1, plan.getSegmentOccurrences().get(1).sorters().getFirst(), 3, 1, 1)
				), collector.getPlacements());
			});
		}

		/** The placing sorter's own order restarts when a segment moves to its next sorter. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps segment position distinct from each embedded sorter's local rank")
		void shouldKeepSegmentAndSorterPositionsSeparateWhenSeveralSortersPlaceKeys(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), orderBy(segments(
					segment(orderBy(attributeNatural("score", DESC), entityPrimaryKeyNatural(ASC))),
					segment(orderBy(entityPrimaryKeyNatural(DESC)))
				)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final RankingCollector collector = placementCollector(plan);
				final List<SorterOrigin> embedded = plan.getSegmentOccurrences().getFirst().sorters();
				assertEquals(List.of(
					new PagePlacement(0, 3, 0, embedded.get(1), 1, 1, 1),
					new PagePlacement(3, 6, 0, embedded.get(2), 4, 1, 4)
				), collector.getPlacements());
				assertArrayEquals(new int[]{4, 3, 2, 1, 5, 6}, plan.getPrimaryKeys());
			});
		}

		/** The default order supplies the page keys without sortable data. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Attributes keys without a score to the default order")
		void shouldPlaceEntitiesWithoutTheAttributeInTheDefaultOrder(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), orderBy(attributeNatural("score", DESC)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<PagePlacement> placements = placementCollector(plan).getPlacements();
				assertEquals(2, placements.size());
				final PagePlacement remaining = placements.getLast();
				assertEquals(new PagePlacement(3, 6, null, plan.getSorterOrigins().get(2), 4, 1, null), remaining);
				assertNull(remaining.sorter().origin());
				assertArrayEquals(new int[]{4, 3, 2, 1, 5, 6}, plan.getPrimaryKeys());
			});
		}

		/** The offset skips the best-scored key, which both top-level ranges count in their positions. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Continues global and sorter positions of top-level sorters across the offset")
		void shouldContinuePositionsWhenTopLevelSortersSkipKeys(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderConstraint score = attributeNatural("score", DESC);
				final Query query = query(collection("SegmentedText"), orderBy(score), require(strip(1, 5)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<SorterOrigin> origins = plan.getSorterOrigins();
				final SorterOrigin indexed = origins.get(1);
				assertSame(score, indexed.origin());
				assertInstanceOf(PreSortedRecordsSorter.class, indexed.sorter());
				assertEquals(List.of(
					new PagePlacement(0, 2, null, indexed, 2, 2, null),
					new PagePlacement(2, 5, null, origins.get(2), 4, 1, null)
				), placementCollector(plan).getPlacements());
				assertArrayEquals(new int[]{3, 2, 1, 5, 6}, plan.getPrimaryKeys());
			});
		}

		/** The fallback retains its positional origin when the planned default leaves the page open. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Attributes the implicit fallback after the top-level list")
		void shouldRecordFallbackWhenThePlannedDefaultLeavesInput(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), orderBy(attributeNatural("score", DESC)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<Sorter> sorters = new ArrayList<>(plan.getSorters());
				sorters.set(sorters.size() - 1, (context, result, skipped) -> context);
				writeField(QueryPlan.class, plan, "sorters", sorters);
				final PagePlacement remaining = placementCollector(plan).getPlacements().getLast();
				assertEquals(new PagePlacement(3, 6, null, plan.getSorterOrigins().getLast(), 4, 1, null), remaining);
				assertArrayEquals(new int[]{4, 3, 2, 1, 5, 6}, plan.getPrimaryKeys());
			});
		}

		/** The early offset exit must leave every sorter uninvoked. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves the sorter list untouched when the strip starts beyond the total")
		void shouldReturnNoPlacementsWhenOffsetIsPastTotal(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(strip(100, 1)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<QueryExecutionContext> observed = new ArrayList<>();
				observeSegmentExecution(plan, observed);
				plan.execute();
				assertArrayEquals(new int[0], plan.getPrimaryKeys());
				assertTrue(observed.isEmpty());
			});
		}

		/** Alternative verification uses dry runs, while each real run gets a fresh collector. */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Captures segment rows independently in each real execution after alternative verification")
		void shouldCaptureSegmentsOnlyInRealExecutionWhenAlternativesAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("LinkedOwner"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("amber "), referenceHaving("linked", entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)),
					orderBy(segments(
						segment(entityHaving(entityPrimaryKeyInSet(999)), orderBy(entityPrimaryKeyNatural(ASC))),
						segment(orderBy(relevanceText()))
					)),
					require(page(1, 1), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				assertRankingDemandParity(evita, session, query);
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final IndexSelectionVisitor selection = new IndexSelectionVisitor(context);
				selection.visit(query.getFilterBy());
				assertEquals(2, selection.getTargetIndexes().stream()
					.filter(TargetIndexes::isEligibleForSeparateQueryPlan)
					.count());
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<QueryExecutionContext> observed = new ArrayList<>();
				observeSegmentExecution(plan, observed);
				plan.execute(RandomUtils.getFrozenRandom());
				assertEquals(1, observed.size());
				final QueryExecutionContext dryRun = observed.removeFirst();
				assertTrue(dryRun.isDryRun());
				assertNull(dryRun.getRankingCollector());
				plan.execute();
				plan.execute();
				assertEquals(2, observed.size());
				assertNotSame(observed.getFirst().getRankingCollector(), observed.getLast().getRankingCollector());
				for (final QueryExecutionContext execution : observed) {
					final RankingCollector collector = execution.getRankingCollector();
					assertSegmentTake(collector.getSegmentInvocation(0), 0, 0, null, true);
					assertSegmentTake(collector.getSegmentInvocation(1), 1, 0, 1, true);
					assertEquals(1, collector.getPlacements().size());
				}
			});
		}
	}

	/** Selects the six live keys used by the relevance paging cases. */
	@Nonnull
	private static FilterBy segmentedTextFilter() {
		return filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz "));
	}

	/** Orders the first two keys by relevance and the rest by descending code. */
	@Nonnull
	private static Query segmentedTextQuery(@Nonnull Require requirement) {
		return query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
			segment(orderBy(relevanceText()), limit(2)), segment(orderBy(attributeNatural("code", DESC)))
		)), requirement);
	}

	/** Checks that a plan publishes the actual list elements and the trailing fallback. */
	private static void assertPlannedSorterOrigins(@Nonnull QueryPlan plan) {
		final List<Sorter> sorters = List.copyOf(plan.getSorters());
		final List<SorterOrigin> origins = plan.getSorterOrigins();
		assertEquals(sorters.size() + 1, origins.size());
		for (int i = 0; i < sorters.size(); i++) {
			assertSame(sorters.get(i), origins.get(i).sorter());
		}
		assertSame(NoSorter.INSTANCE, origins.getLast().sorter());
		assertNull(origins.getLast().origin());
	}

	/** Checks a row's position, take and finality. */
	private static void assertSegmentTake(
		@Nullable SegmentInvocation invocation, int written, int skipped, @Nullable Integer firstPosition,
		boolean complete
	) {
		assertNotNull(invocation);
		assertEquals(written, invocation.written());
		assertEquals(skipped, invocation.skipped());
		assertEquals(written + skipped, invocation.taken());
		assertEquals(firstPosition, invocation.firstPosition());
		assertEquals(complete, invocation.complete());
	}

	/** Observes the execution context of each run through its real top-level sorters. */
	private static void observeSegmentExecution(
		@Nonnull QueryPlan plan, @Nonnull List<QueryExecutionContext> observed
	) {
		writeField(QueryPlan.class, plan, "sorters", plan.getSorters().stream().map(
			sorter -> (Sorter) (context, result, skipped) -> {
				final QueryExecutionContext execution = context.queryContext();
				if (observed.isEmpty() || observed.getLast() != execution) {
					observed.add(execution);
				}
				return sorter.sortAndSlice(context, result, skipped);
			}
		).toList());
	}

	/** Executes a plan and obtains its collector through the sorting context. */
	@Nonnull
	private static RankingCollector placementCollector(@Nonnull QueryPlan plan) {
		final List<QueryExecutionContext> observed = new ArrayList<>();
		observeSegmentExecution(plan, observed);
		plan.execute();
		final RankingCollector collector = observed.getFirst().getRankingCollector();
		assertNotNull(collector);
		return collector;
	}

	/** Verifies named-key evidence, segment outcomes and response parity through real query plans. */
	@Nested
	@DisplayName("Named primary keys in relevance orderings and segments")
	class NamedKeyCapture {
		/** A complete candidate vector yields ranks on either side of the captured prefix. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Ranks named keys on and off the page when one ordering ranks")
		void shouldRankNamedKeysOnAndOffThePageWhenOneOrderingRanks(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(relevanceText()),
					require(page(1, 3)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 2, 5);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final RankingCollector collector = placementCollector(plan);
				assertArrayEquals(new int[]{1, 2, 3}, plan.getPrimaryKeys());
				for (final int key : new int[]{2, 5}) {
					final NamedKeyRanking ranking = collector.getNamedKeyRankings(key).getFirst();
					assertNamedKeyRank(observed.getFirst(), ranking, key);
					assertEquals(RANKED, ranking.status());
					assertTrue(ranking.inInput());
					assertTrue(ranking.candidate());
					assertEquals(3, ranking.lastWrittenRank());
					assertEquals(3, ranking.invocation().keys()[ranking.lastWrittenRank() - 1]);
					assertEquals(key == 2 ? Integer.valueOf(2) : null, ranking.position());
				}
			});
		}

		/** A skipped relevance key has a global position even though it was absent from the returned page. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps positions of skipped keys on a later page")
		void shouldKeepPositionsOfSkippedKeysWhenPageIsNotFirst(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(relevanceText()),
					require(page(2, 2)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 1, 4, 6);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final RankingCollector collector = placementCollector(plan);
				assertArrayEquals(new int[]{3, 4}, plan.getPrimaryKeys());
				final NamedKeyRanking skipped = collector.getNamedKeyRankings(1).getFirst();
				final NamedKeyRanking written = collector.getNamedKeyRankings(4).getFirst();
				final NamedKeyRanking beyond = collector.getNamedKeyRankings(6).getFirst();
				assertNamedKeyRank(observed.getFirst(), skipped, 1);
				assertNamedKeyRank(observed.getFirst(), written, 4);
				assertNamedKeyRank(observed.getFirst(), beyond, 6);
				assertEquals(2, skipped.invocation().localSkipped());
				assertEquals(1, skipped.position());
				assertEquals(4, written.position());
				assertNull(beyond.position());
			});
		}

		/** Equal composites order signed keys the same way in the prefix and in the off-page ranking. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Breaks equal scores by ascending signed primary key")
		void shouldBreakTiesByAscendingSignedPrimaryKey(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final int[] keys = {-2, 2, 5};
				final FilterBy filter = segmentedTextFilter();
				final OrderBy order = orderBy(relevanceText());
				final Query query = query(collection("SignedTieText"), filter, order, require(page(1, 1)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, keys);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final RankingCollector collector = placementCollector(plan);
				final NamedKeyRanking winner = collector.getNamedKeyRankings(-2).getFirst();
				for (int i = 0; i < keys.length; i++) {
					final NamedKeyRanking ranking = collector.getNamedKeyRankings(keys[i]).getFirst();
					assertNamedKeyRank(observed.getFirst(), ranking, i + 1);
					assertEquals(winner.composite(), ranking.composite());
					assertEquals(i == 0 ? Integer.valueOf(1) : null, ranking.position());
				}
				assertArrayEquals(new int[]{-2}, plan.getPrimaryKeys());
				final QueryPlan all = namedKeyPlan(evita, session,
					query(collection("SignedTieText"), filter, order, require(page(1, 3))), keys);
				all.execute();
				assertArrayEquals(keys, all.getPrimaryKeys());
			});
		}

		/** A zero score can reach a fallback only when the relevance sorter hands its remainder on. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Distinguishes zero handed on from zero cut by the page")
		void shouldTellZeroHandedOnFromZeroCutByThePage(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final int pageSize : new int[]{3, 1}) {
					final Query query = query(collection("WideKeys"), filterBy(entityLocaleEquals(Locale.ENGLISH),
						or(textMatches("quartz cobalt "), entityPrimaryKeyInSet(1, 3))),
						orderBy(relevanceText()), require(page(1, pageSize)));
					final QueryPlan plan = namedKeyPlan(evita, session, query, 3);
					final NamedKeyRanking ranking = placementCollector(plan).getNamedKeyRankings(3).getFirst();
					assertTrue(ranking.candidate());
					assertEquals(0L, ranking.composite());
					assertNull(ranking.localRank());
					assertEquals(2, ranking.invocation().matched());
					assertEquals(pageSize > 1, ranking.handedOn());
					assertArrayEquals(pageSize > 1 ? new int[]{65_537, 1, 3} : new int[]{65_537},
						plan.getPrimaryKeys());
				}
			});
		}

		/** Scope restriction affects candidacy after the sorter receives its input. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Shows an out-of-scope key as input only")
		void shouldReportKeyOutsideTheOrderingScopeAsInputOnly(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Scopes"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(inScope(LIVE, relevanceText())));
				final NamedKeyRanking ranking = placementCollector(namedKeyPlan(evita, session, query, 3))
					.getNamedKeyRankings(3).getFirst();
				assertTrue(ranking.inInput());
				assertFalse(ranking.candidate());
				assertNull(ranking.localRank());
				assertTrue(ranking.handedOn());
			});
		}

		/** An archived key cannot reach sorting in the live result. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports a key outside the result as never seen by sorting")
		void shouldReportKeyOutsideTheResultAsNeverSeen(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				final RankingCollector collector = placementCollector(namedKeyPlan(evita, session, query, 7));
				final List<NamedKeyRanking> rankings = collector.getNamedKeyRankings(7);
				assertEquals(1, rankings.size());
				assertFalse(rankings.getFirst().inInput());
				assertNull(rankings.getFirst().takenBy());
				assertEquals(List.of(
					new NamedKeySegmentOutcome(7, 0, false, null, false, true, null),
					new NamedKeySegmentOutcome(7, 1, false, null, false, false, null)
				), collector.getNamedKeySegmentOutcomes(7));
			});
		}

		/**
		 * A full page leaves later orderings and segments unvisited, and a ranking without an invocation still answers
		 * every derived accessor.
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps the statuses of planned orderings behind a full page")
		void shouldReportOrderingsTheChainNeverReached(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingCollector collector = placementCollector(
					namedKeyPlan(evita, session, segmentPage(require(page(1, 1))), 2, 4)
				);
				for (final int key : new int[]{2, 4}) {
					final List<NamedKeyRanking> rankings = collector.getNamedKeyRankings(key);
					assertEquals(List.of(NO_TEXT_SOURCE, RANKED, NOT_REACHED),
						rankings.stream().map(NamedKeyRanking::status).toList());
					assertNull(rankings.getLast().invocation());
					assertFalse(rankings.getLast().inInput());
					assertNull(rankings.getLast().localRank());
					for (final NamedKeyRanking withoutInvocation : List.of(rankings.getFirst(), rankings.getLast())) {
						assertNull(withoutInvocation.invocation());
						assertNull(withoutInvocation.position());
						assertFalse(withoutInvocation.handedOn());
						assertNull(withoutInvocation.lastWrittenRank());
					}
					assertEquals(List.of(0),
						collector.getNamedKeySegmentOutcomes(key).stream().map(NamedKeySegmentOutcome::segment)
							.toList());
				}
			});
		}

		/** Both enabled demand forms capture identical rows, prefixes and placing constraints. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Captures the same ranks, segment outcomes and placements with explained entities alone")
		void shouldCaptureNamedKeysWithoutTheRankingOutput(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				final int[] keys = {1, 4};
				final List<TextMatchesOccurrenceDemand> demands = namedKeySortDemands(keys);
				final RankingCollector named = placementCollector(namedKeyPlan(evita, session, query, keys));
				final RankingCollector both = placementCollector(QueryPlanner.planQuery(
					rankingContext(evita, session, query, demands.getLast())
				));
				assertFalse(demands.getFirst().contains(RANKING));
				for (final int key : keys) {
					assertSameNamedKeyEvidence(
						both.getNamedKeyRankings(key).getFirst(), named.getNamedKeyRankings(key).getFirst()
					);
					assertEquals(both.getNamedKeySegmentOutcomes(key), named.getNamedKeySegmentOutcomes(key));
				}
				final List<PagePlacement> placements = named.getPlacements();
				assertEquals(2, placements.size());
				assertSamePlacements(both.getPlacements(), placements);
			});
		}

		/** A ranking-only execution never allocates per-key data. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves named-key storage unallocated for ranking-only capture")
		void shouldDoNoNamedKeyWorkWhenOnlyRankingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				for (final TextMatchesOccurrenceDemand demand : namedKeySortDemands(1)) {
					assertDemandParity(evita, session, query, demand);
				}
				final RankingCollector collector = placementCollector(rankingPlan(evita, session, query));
				assertFalse(collector.hasNamedKeys());
				assertNull(readField(RankingCollector.class, collector, "namedKeyCapture"));
				assertThrows(GenericEvitaInternalError.class, () -> collector.getNamedKeyRankings(1));
			});
		}

		/** Debug verification shares the plan across dry and real executions with fresh evidence for each real run. */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Records named keys only in real executions after alternative verification")
		void shouldRecordNamedKeysOnlyInRealExecutionWhenAlternativesAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("LinkedOwner"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("amber "), referenceHaving("linked", entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)), orderBy(segments(
						segment(entityHaving(entityPrimaryKeyInSet(999)), orderBy(entityPrimaryKeyNatural(ASC))),
						segment(orderBy(relevanceText()))
					)),
					require(page(1, 1), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				final TextMatchesOccurrenceDemand demand = namedKeySortDemands(1, 2).getFirst();
				final QueryPlan plan = namedKeyPlan(evita, session, query, 1, 2);
				final QueryPlanningContext context = rankingContext(evita, session, query, demand);
				final IndexSelectionVisitor selection = new IndexSelectionVisitor(context);
				selection.visit(query.getFilterBy());
				assertEquals(2, selection.getTargetIndexes().stream()
					.filter(TargetIndexes::isEligibleForSeparateQueryPlan).count());

				final List<QueryExecutionContext> observed = new ArrayList<>();
				observeSegmentExecution(plan, observed);
				plan.execute(RandomUtils.getFrozenRandom());
				assertEquals(1, observed.size());
				final QueryExecutionContext dryRun = observed.removeFirst();
				assertTrue(dryRun.isDryRun());
				assertNull(dryRun.getRankingCollector());
				plan.execute();
				plan.execute();
				assertEquals(2, observed.size());
				assertNotSame(observed.getFirst().getRankingCollector(), observed.getLast().getRankingCollector());
				for (final QueryExecutionContext execution : observed) {
					final RankingCollector collector = execution.getRankingCollector();
					assertEquals(1, collector.getInvocations().size());
					for (final int key : new int[]{1, 2}) {
						final List<NamedKeyRanking> rankings = collector.getNamedKeyRankings(key);
						assertEquals(1, rankings.size());
						assertSame(collector.getInvocations().getFirst(), rankings.getFirst().invocation());
						assertEquals(List.of(0, 1),
							collector.getNamedKeySegmentOutcomes(key).stream().map(NamedKeySegmentOutcome::segment)
								.toList());
						assertEquals(key == 1, rankings.getFirst().inInput());
					}
				}
			});
		}

		/** A skipped take counts and the later ordering ranks the other candidates afresh. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Names the segment that skipped a key before a later relevance ordering")
		void shouldNameTheSegmentThatTookTheKeyBeforeTheOrdering(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
					segment(entityHaving(attributeGreaterThan("score", 10)), orderBy(attributeNatural("score", DESC)),
						limit(1)),
					segment(orderBy(relevanceText()))
				)), require(strip(1, 3)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 1, 3, 4, 6);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final RankingCollector collector = placementCollector(plan);
				assertArrayEquals(new int[]{1, 2, 3}, plan.getPrimaryKeys());
				assertEquals(1, collector.getSegmentInvocation(0).skipped());
				assertEquals(new NamedKeySegmentOutcome(4, 0, true, true, true, true, true),
					collector.getNamedKeySegmentOutcomes(4).getFirst());
				final NamedKeyRanking skipped = collector.getNamedKeyRankings(4).getFirst();
				assertFalse(skipped.inInput());
				assertEquals(0, skipped.takenBy());
				assertNull(skipped.position());

				assertEquals(new NamedKeySegmentOutcome(3, 0, true, true, false, true, null),
					collector.getNamedKeySegmentOutcomes(3).getFirst());
				final NamedKeyRanking third = collector.getNamedKeyRankings(3).getFirst();
				assertNamedKeyRank(observed.getFirst(), third, 3);
				assertEquals(4, third.position());

				assertEquals(new NamedKeySegmentOutcome(1, 0, true, false, false, true, null),
					collector.getNamedKeySegmentOutcomes(1).getFirst());
				final NamedKeyRanking first = collector.getNamedKeyRankings(1).getFirst();
				assertNamedKeyRank(observed.getFirst(), first, 1);
				assertEquals(2, first.position());

				assertEquals(List.of(
					new NamedKeySegmentOutcome(6, 0, true, false, false, true, null),
					new NamedKeySegmentOutcome(6, 1, true, true, false, false, true)
				), collector.getNamedKeySegmentOutcomes(6));
				final NamedKeyRanking beyond = collector.getNamedKeyRankings(6).getFirst();
				assertNamedKeyRank(observed.getFirst(), beyond, 5);
				assertNull(beyond.position());
			});
		}

		/** Segment attribution also reaches a following relevance ordering outside of any segment. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Names each earlier taking segment from a top-level relevance ordering")
		void shouldNameTheSegmentWhenATopLevelOrderingFollowsIt(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
					segment(entityHaving(attributeGreaterThan("score", 10)), orderBy(attributeNatural("score", DESC))),
					segment(entityHaving(entityPrimaryKeyInSet(2)), orderBy(entityPrimaryKeyNatural(ASC)))
				), relevanceText()));
				final RankingCollector collector = placementCollector(namedKeyPlan(evita, session, query, 1, 2, 3, 4));
				for (final int key : new int[]{2, 3, 4}) {
					final NamedKeyRanking ranking = collector.getNamedKeyRankings(key).getFirst();
					assertNull(ranking.segment());
					assertFalse(ranking.inInput());
					assertEquals(key == 2 ? 1 : 0, ranking.takenBy());
				}
				final NamedKeyRanking first = collector.getNamedKeyRankings(1).getFirst();
				assertEquals(RANKED, first.status());
				assertTrue(first.candidate());
				assertNull(first.takenBy());
			});
		}

		/**
		 * A negative key is found in the written page range when the segment fills the page and among the drained keys
		 * when it skips the key and leaves the page open; either way the predicate and the later ordering see it.
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Records the take of a negative key whether the segment fills the page or leaves it open")
		void shouldRecordTheTakeOfANegativeKeyWhenThePageFillsOrStaysOpen(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final int pageNumber : new int[]{1, 2}) {
					final Query query = query(collection("SignedTieText"), segmentedTextFilter(), orderBy(segments(
						segment(entityHaving(entityPrimaryKeyInSet(-2, 2)), orderBy(relevanceText()), limit(1)),
						segment(orderBy(relevanceText()))
					)), require(page(pageNumber, 1)));
					final QueryPlan plan = namedKeyPlan(evita, session, query, -2, 5);
					final RankingCollector collector = placementCollector(plan);
					assertArrayEquals(new int[]{pageNumber == 1 ? -2 : 2}, plan.getPrimaryKeys());
					assertEquals(new NamedKeySegmentOutcome(-2, 0, true, true, true, true, true),
						collector.getNamedKeySegmentOutcomes(-2).getFirst());
					assertEquals(new NamedKeySegmentOutcome(5, 0, true, false, false, true, null),
						collector.getNamedKeySegmentOutcomes(5).getFirst());
					final NamedKeyRanking later = collector.getNamedKeyRankings(-2).getLast();
					assertEquals(pageNumber == 1 ? NOT_REACHED : RANKED, later.status());
					assertFalse(later.inInput());
					assertEquals(0, later.takenBy());
				}
			});
		}

		/** Pick-first reference segments run inline without a numbered segment identity. */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Records no segment outcome or attribution for a pick-first inline segment")
		void shouldRecordNoOutcomeWhenAnInlineSegmentTakesTheKey(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"), segmentedTextFilter(), orderBy(referenceProperty("r",
					segments(segment(orderBy(entityPrimaryKeyNatural(ASC)), limit(1)),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))), relevanceText()));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 1, 3);
				final RankingCollector collector = placementCollector(plan);
				assertTrue(plan.getSegmentOccurrences().isEmpty());
				for (final int key : new int[]{1, 3}) {
					assertTrue(collector.getNamedKeySegmentOutcomes(key).isEmpty());
					assertNull(collector.getNamedKeyRankings(key).getFirst().takenBy());
				}
				final NamedKeyRanking ranking = collector.getNamedKeyRankings(3).getFirst();
				assertNotNull(ranking.invocation());
				assertFalse(ranking.inInput());
				assertTrue(collector.getPlacements().stream().filter(it -> "r".equals(it.sorter().referenceName()))
					.anyMatch(it -> IntStream.range(it.from(), it.to()).anyMatch(i -> plan.getPrimaryKeys()[i] == 3)));
			});
		}

		/** An earlier non-segment sorter can consume a key without giving it segment attribution. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves segment attribution empty after an earlier top-level attribute skip")
		void shouldLeaveTakenByEmptyWhenAnEarlierTopLevelSorterConsumedTheKey(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("SegmentedText"), segmentedTextFilter(),
					orderBy(attributeNatural("score", DESC), relevanceText()), require(strip(1, 3)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 4);
				final RankingCollector collector = placementCollector(plan);
				assertArrayEquals(new int[]{3, 2, 1}, plan.getPrimaryKeys());
				final NamedKeyRanking ranking = collector.getNamedKeyRankings(4).getFirst();
				assertFalse(ranking.inInput());
				assertNull(ranking.takenBy());
				assertNull(ranking.position());
				assertTrue(collector.getNamedKeySegmentOutcomes(4).isEmpty());
			});
		}

		/** An open page and spare capacity establish that the segment could not place a filter-passing key. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Proves a key is unsortable when the segment ends below its limit")
		void shouldProveNotSortableWhenTheSegmentEndsBelowItsLimit(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingCollector collector = placementCollector(
					namedKeyPlan(evita, session, namedKeyAttributeSegmentQuery(5), 1)
				);
				assertEquals(new NamedKeySegmentOutcome(1, 0, true, true, false, false, false),
					collector.getNamedKeySegmentOutcomes(1).getFirst());
			});
		}

		/** A full attribute limit leaves identical evidence for a sortable and an unsortable key beyond it. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves sortability unknown beyond a filled attribute limit")
		void shouldLeaveSortabilityOpenWhenTheLimitFillsAnAttributeSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RankingCollector collector = placementCollector(
					namedKeyPlan(evita, session, namedKeyAttributeSegmentQuery(2), 1, 2)
				);
				for (final int key : new int[]{1, 2}) {
					assertEquals(new NamedKeySegmentOutcome(key, 0, true, true, false, true, null),
						collector.getNamedKeySegmentOutcomes(key).getFirst());
				}
			});
		}

		/** Relevance supplies evidence of sortability beyond the prefix that fills the limit. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Establishes sortability from a relevance score beyond a full segment limit")
		void shouldEstablishSortabilityFromRelevanceWhenTheLimitFills(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 10)));
				final RankingCollector collector = placementCollector(namedKeyPlan(evita, session, query, 4));
				assertEquals(new NamedKeySegmentOutcome(4, 0, true, true, false, true, true),
					collector.getNamedKeySegmentOutcomes(4).getFirst());
			});
		}

		/** Relevance can establish a rank and sortability even with the segment unfinished. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves the segment take open when the page ends inside its limit")
		void shouldLeaveOutcomeOpenWhenThePageEndsInsideTheSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = segmentedTextQuery(require(page(1, 1)));
				final QueryPlan plan = namedKeyPlan(evita, session, query, 2);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final RankingCollector collector = placementCollector(plan);
				assertEquals(List.of(new NamedKeySegmentOutcome(2, 0, true, true, false, false, true)),
					collector.getNamedKeySegmentOutcomes(2));
				final NamedKeyRanking ranking = collector.getNamedKeyRankings(2).getFirst();
				assertNamedKeyRank(observed.getFirst(), ranking, 2);
				assertNull(ranking.position());
			});
		}

		/** An evaluated empty predicate differs from a predicate skipped because the segment has no sorters. */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Records the empty-predicate and no-sorter segment exits")
		void shouldRecordBothEmptySegmentExits(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Segment next = segment(orderBy(entityPrimaryKeyNatural(ASC)));
				final Query empty = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
					segment(entityHaving(entityPrimaryKeyInSet(999)), orderBy(relevanceText())), next
				)));
				final RankingCollector collector = placementCollector(namedKeyPlan(evita, session, empty, 1));
				assertEquals(new NamedKeySegmentOutcome(1, 0, true, false, false, false, null),
					collector.getNamedKeySegmentOutcomes(1).getFirst());
				final NamedKeyRanking ranking = collector.getNamedKeyRankings(1).getFirst();
				assertEquals(NO_CANDIDATES, ranking.status());
				assertFalse(ranking.inInput());

				for (final boolean hasPredicate : new boolean[]{true, false}) {
					final Segment first = hasPredicate ?
						segment(entityHaving(attributeGreaterThan("score", 10)), orderBy(relevanceText())) :
						segment(orderBy(relevanceText()));
					final Query noText = query(collection("SegmentedText"), orderBy(segments(first, next)));
					final RankingCollector noSorter = placementCollector(namedKeyPlan(evita, session, noText, 1));
					assertEquals(new NamedKeySegmentOutcome(1, 0, true, hasPredicate ? null : Boolean.TRUE,
						false, false, false), noSorter.getNamedKeySegmentOutcomes(1).getFirst());
					assertEquals(NO_TEXT_SOURCE, noSorter.getNamedKeyRankings(1).getFirst().status());
				}
			});
		}
	}

	/** Checks the public entity record against the scores and page placements in the ranking record. */
	@Nested
	@Tag(ENGINE)
	@Tag(QUERY)
	@Tag(FULLTEXT)
	@DisplayName("Explaining entities off the page")
	class ExplainedOffThePage {

		/**
		 * A typo pushes a matching key below the page, while the page and its ranking stay intact.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Compares a lower-ranked typo match with the last entity this ordering placed")
		void shouldCompareTheKeyWithTheLastEntityOnThePageWhenItRanksBelowThePage(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("blackberry "));
				final OrderBy order = orderBy(relevanceText());
				final Query plain = query(collection("TypoText"), filter, order, require(page(1, 3)));
				final Query explained = query(collection("TypoText"), filter, order,
					require(page(1, 3), queryTelemetry(explainMissingPrimaryKeys(9))));
				final EvitaResponse<EntityReference> baseline = session.query(plain, EntityReference.class);
				final EvitaResponse<EntityReference> response = session.query(explained, EntityReference.class);
				assertEquals(baseline.getRecordPage(), response.getRecordPage());
				assertEquals(baseline.getTotalRecordCount(), response.getTotalRecordCount());

				final EntityExplanation record = readExplainedOffPageKeys(response);
				final OrderingRank row = record.entities().getFirst().orderings().getFirst();
				assertEquals(RANKED, row.status());
				assertEquals(6, row.rank());
				assertNull(row.position());
				assertEquals(1, row.score().typoDistance());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, plain), 9, row);

				final RankingExplanation ranking = readPageRanking(session.query(
					query(collection("TypoText"), filter, order, require(page(1, 3), queryTelemetry(textRanking()))),
					EntityReference.class
				));
				final EvitaResponse<EntityReference> combined = session.query(query(collection("TypoText"), filter,
					order, require(page(1, 3), queryTelemetry(explainMissingPrimaryKeys(9), textRanking()))),
					EntityReference.class);
				assertEquals(ranking, readPageRanking(combined));
				assertEquals(record, readExplainedOffPageKeys(combined));
				final RankingOrdering ordering = ranking.orderings().getFirst();
				assertEquals(ordering.ordering(), row.ordering());
				assertEquals(ordering.status(), row.status());
				assertCapturedPageBoundary(ranking, row, 3, 3, 3);
				assertEquals(0, row.lastOnPage().score().typoDistance());
				assertTrue(record.toString().contains("decided by quality: typos 0 vs 1"));
			});
		}

		/**
		 * A skipped take, an attribute limit and a failed predicate leave different evidence.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Explains a skipped take, a full attribute limit and a failed segment filter")
		void shouldExplainTakenByLimitAndFilterWhenAnEarlierSegmentRan(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderBy order = orderBy(segments(
					segment(entityHaving(attributeGreaterThan("score", 10)), orderBy(attributeNatural("score", DESC)),
						limit(1)),
					segment(orderBy(relevanceText()))
				));
				final Query explained = query(collection("SegmentedText"), segmentedTextFilter(), order,
					require(strip(1, 2), queryTelemetry(explainMissingPrimaryKeys(3, 4, 6))));
				final EvitaResponse<EntityReference> response = session.query(explained, EntityReference.class);
				assertArrayEquals(new int[]{1, 2}, response.getPrimaryKeys());
				final EntityExplanation record = readExplainedOffPageKeys(response);
				final List<ExplainedEntity> keys = record.entities();
				assertEquals(List.of(3, 4, 6), keys.stream().map(ExplainedEntity::primaryKey).toList());
				final ExplainedEntity limited = keys.getFirst();
				final ExplainedEntity taken = keys.get(1);
				final ExplainedEntity excluded = keys.getLast();
				assertEquals(0, taken.takenBy());
				assertTrue(taken.notTakenBy().isEmpty());
				assertEquals(0, taken.orderings().getFirst().ordering());
				assertEquals(0, taken.orderings().getFirst().takenBy());

				assertEquals(List.of(new NotTakenBy(0, LIMIT, null), new NotTakenBy(1, NOT_ASSESSED, true)),
					limited.notTakenBy());
				final OrderingRank limitedRow = limited.orderings().getFirst();
				assertEquals(3, limitedRow.rank());
				assertNull(limitedRow.position());
				assertEquals(
					List.of(new NotTakenBy(0, NotTakenReason.FILTER, null), new NotTakenBy(1, NOT_ASSESSED, true)),
					excluded.notTakenBy()
				);
				final OrderingRank excludedRow = excluded.orderings().getFirst();
				assertEquals(5, excludedRow.rank());

				final RankingExplanation oracle = readDefaultPolicyRanking(session, explained);
				assertCapturedOffPageScore(oracle, 3, limitedRow);
				assertCapturedOffPageScore(oracle, 6, excludedRow);
				final RankingExplanation samePage = readPageRanking(session.query(
					query(collection("SegmentedText"), segmentedTextFilter(), order,
						require(strip(1, 2), queryTelemetry(explainMissingPrimaryKeys(3, 4, 6), textRanking()))),
					EntityReference.class
				));
				assertCapturedPageBoundary(samePage, limitedRow, 2, 2, 3);
				assertCapturedPageBoundary(samePage, excludedRow, 2, 2, 3);
				assertEquals("""
					#3 IN_RESULT_OFF_PAGE · scope LIVE
					  not taken by segment 0: limit full (sortability not established) · segment 1: not assessed
					  ordering 0 (segment 1, RANKED) · rank 3 · words 1, typos 0, inexact 0, strength 226
					    last on the page: #2 · rank 2 · position 3 · words 1, typos 0, inexact 0, strength 231 · \
					same quality, decided by strength: 231 vs 226
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					#4 IN_RESULT_OFF_PAGE · scope LIVE · taken by segment 0
					  ordering 0 (segment 1, RANKED) · taken by segment 0
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					#6 IN_RESULT_OFF_PAGE · scope LIVE
					  not taken by segment 0: failed its filter · segment 1: not assessed
					  ordering 0 (segment 1, RANKED) · rank 5 · words 1, typos 0, inexact 0, strength 168
					    last on the page: #2 · rank 2 · position 3 · words 1, typos 0, inexact 0, strength 231 · \
					same quality, decided by strength: 231 vs 168
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					""", record.toString());
			});
		}

		/**
		 * A nonzero composite proves the first segment could have placed the key beyond its limit.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Establishes sortability when relevance fills a segment limit")
		void shouldReportAnExactLimitWhenRelevanceFilledTheSegment(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query explained = segmentedTextQuery(
					require(page(1, 3), queryTelemetry(explainMissingPrimaryKeys(4)))
				);
				final ExplainedEntity key = readExplainedOffPageKeys(session.query(explained, EntityReference.class))
					.entities().getFirst();
				assertEquals(List.of(new NotTakenBy(0, LIMIT, true), new NotTakenBy(1, NOT_ASSESSED, null)),
					key.notTakenBy());
				final OrderingRank row = key.orderings().getFirst();
				assertEquals(0, row.ordering());
				assertEquals(0, row.segment());
				assertEquals(4, row.rank());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, explained), 4, row);
				final RankingExplanation ranking = readPageRanking(session.query(segmentedTextQuery(
					require(page(1, 3), queryTelemetry(explainMissingPrimaryKeys(4), textRanking()))
				), EntityReference.class));
				assertCapturedPageBoundary(ranking, row, 2, 2, 2);
			});
		}

		/**
		 * When the attribute segment finishes with space, it can establish that a key is unsortable.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Distinguishes an unsortable key from a limit reached by the earlier segment")
		void shouldReportNotSortableWhenTheSegmentEndedBelowItsLimit(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderBy order = orderBy(segments(
					segment(orderBy(attributeNatural("score", DESC)), limit(5)), segment(orderBy(relevanceText()))
				));
				final Query explained = query(collection("SegmentedText"), segmentedTextFilter(), order,
					require(page(1, 4), queryTelemetry(explainMissingPrimaryKeys(5))));
				final ExplainedEntity key = readExplainedOffPageKeys(session.query(explained, EntityReference.class))
					.entities().getFirst();
				assertEquals(List.of(new NotTakenBy(0, NOT_SORTABLE, false), new NotTakenBy(1, NOT_ASSESSED, true)),
					key.notTakenBy());
				final OrderingRank row = key.orderings().getFirst();
				assertEquals(2, row.rank());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, explained), 5, row);
				final RankingExplanation ranking = readPageRanking(session.query(query(collection("SegmentedText"),
					segmentedTextFilter(), order, require(page(1, 4),
						queryTelemetry(explainMissingPrimaryKeys(5), textRanking()))), EntityReference.class));
				assertCapturedPageBoundary(ranking, row, 1, 1, 4);
			});
		}

		/**
		 * A zero-scoring candidate may be handed on or discarded when the relevance window fills.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Distinguishes an unscored candidate handed on from one cut by the window")
		void shouldTellAZeroHandedOnFromAZeroCutByTheWindow(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterBy filter = filterBy(entityLocaleEquals(Locale.ENGLISH),
					or(textMatches("plain "), entityPrimaryKeyInSet(1)));
				for (final int size : new int[]{5, 3}) {
					final EntityExplanation record = readExplainedOffPageKeys(session.query(query(
						collection("SegmentedText"), filter, orderBy(relevanceText()),
						require(page(1, size), queryTelemetry(explainMissingPrimaryKeys(1)))
					), EntityReference.class));
					final OrderingRank row = record.entities().getFirst().orderings().getFirst();
					assertTrue(row.received());
					assertTrue(row.candidate());
					assertNull(row.rank());
					assertNull(row.score());
					assertEquals(size == 5, row.handedOn());
					assertTrue(record.toString().endsWith(
						"  ordering 0 (RANKED) · scored nothing, " + (size == 5 ? "handed on" : "window full") + "\n" +
							"""
							  textMatches('plain ') · source 0 · filterBy › or › textMatches · WORDS_MISSING
							    word 1 "plain": missing
							      text: quartz
							"""
					), record::toString);
				}
			});
		}

		/**
		 * The record includes the ordering and segment that the page never let run.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports unreached orderings and segments without inventing evidence")
		void shouldReportAnOrderingThePageNeverReached(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderBy order = orderBy(segments(
					segment(orderBy(relevanceText()), limit(2)), segment(orderBy(relevanceText()))
				));
				final Query explained = query(collection("SegmentedText"), segmentedTextFilter(), order,
					require(page(1, 2), queryTelemetry(explainMissingPrimaryKeys(3))));
				final EntityExplanation record =
					readExplainedOffPageKeys(session.query(explained, EntityReference.class));
				final ExplainedEntity key = record.entities().getFirst();
				assertEquals(List.of(new NotTakenBy(0, LIMIT, true), new NotTakenBy(1, NOT_ASSESSED, null)),
					key.notTakenBy());
				final OrderingRank first = key.orderings().getFirst();
				assertEquals(3, first.rank());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, explained), 3, first);
				final RankingExplanation ranking = readPageRanking(session.query(query(collection("SegmentedText"),
					segmentedTextFilter(), order, require(page(1, 2),
						queryTelemetry(explainMissingPrimaryKeys(3), textRanking()))), EntityReference.class));
				assertCapturedPageBoundary(ranking, first, 2, 2, 2);
				assertEquals(new OrderingRank(1, 1, NOT_REACHED, false, false, false, null, null, null, null, null),
					key.orderings().getLast());
				assertTrue(record.toString().endsWith("""
					  ordering 1 (segment 1, NOT_REACHED)
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					"""), record::toString);
			});
		}

		/**
		 * A zero-length page lets the first segment skip keys without writing any, so it has nothing to compare with.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps a skipped position and omits the page comparison when the page holds no entity")
		void shouldOmitThePageComparisonWhenAZeroLengthPageWroteNothing(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderBy order = orderBy(segments(
					segment(orderBy(relevanceText()), limit(2)), segment(orderBy(relevanceText()))
				));
				final Query explained = query(collection("SegmentedText"), segmentedTextFilter(), order,
					require(strip(2, 0), queryTelemetry(explainMissingPrimaryKeys(2, 3))));
				final EvitaResponse<EntityReference> response = session.query(explained, EntityReference.class);
				assertArrayEquals(new int[0], response.getPrimaryKeys());
				final EntityExplanation record = readExplainedOffPageKeys(response);
				final RankingExplanation oracle = readDefaultPolicyRanking(session, explained);

				final ExplainedEntity skipped = record.entities().getFirst();
				assertEquals(0, skipped.takenBy());
				final OrderingRank skippedRow = skipped.orderings().getFirst();
				assertEquals(2, skippedRow.rank());
				assertEquals(2, skippedRow.position());
				assertNull(skippedRow.lastOnPage());
				assertCapturedOffPageScore(oracle, 2, skippedRow);

				final ExplainedEntity beyondWindow = record.entities().getLast();
				assertEquals(List.of(new NotTakenBy(0, LIMIT, true), new NotTakenBy(1, NOT_ASSESSED, null)),
					beyondWindow.notTakenBy());
				final OrderingRank row = beyondWindow.orderings().getFirst();
				assertEquals(3, row.rank());
				assertNull(row.position());
				assertNull(row.lastOnPage());
				assertCapturedOffPageScore(oracle, 3, row);
				assertEquals(NOT_REACHED, beyondWindow.orderings().getLast().status());
				assertFalse(record.toString().contains("last on the page"));
			});
		}

		/**
		 * Earlier attribute sorting can skip the key before either a relevance ordering or a segment receives it.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves segment attribution empty when an earlier top-level sorter consumed the key")
		void shouldNotBlameASegmentWhenAnEarlierSorterConsumedTheKey(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Require requirements = require(strip(1, 3), queryTelemetry(explainMissingPrimaryKeys(4)));
				final EvitaResponse<EntityReference> response = session.query(query(collection("SegmentedText"),
					segmentedTextFilter(), orderBy(attributeNatural("score", DESC), relevanceText()), requirements),
					EntityReference.class);
				assertArrayEquals(new int[]{3, 2, 1}, response.getPrimaryKeys());
				final EntityExplanation record = readExplainedOffPageKeys(response);
				final ExplainedEntity key = record.entities().getFirst();
				assertNull(key.takenBy());
				assertTrue(key.notTakenBy().isEmpty());
				assertEquals(new OrderingRank(0, null, RANKED, false, false, false, null, null, null, null, null),
					key.orderings().getFirst());
				assertTrue(record.toString().endsWith("""
					  ordering 0 (RANKED) · not received
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					"""), record::toString);

				final EvitaResponse<EntityReference> segmented = session.query(query(collection("SegmentedText"),
					segmentedTextFilter(), orderBy(attributeNatural("score", DESC),
						segments(segment(orderBy(relevanceText())))), requirements), EntityReference.class);
				final ExplainedEntity notReceived = readExplainedOffPageKeys(segmented).entities().getFirst();
				assertArrayEquals(new int[]{3, 2, 1}, segmented.getPrimaryKeys());
				assertNull(notReceived.takenBy());
				assertEquals(List.of(new NotTakenBy(0, NOT_RECEIVED, null)), notReceived.notTakenBy());
			});
		}

		/**
		 * An off-page key placed in the skipped prefix keeps its real global position.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports the position of a key skipped before the page")
		void shouldShowThePositionOfAKeySkippedBeforeThePage(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query explained = query(collection("SegmentedText"), segmentedTextFilter(),
					orderBy(relevanceText()), require(page(2, 2), queryTelemetry(explainMissingPrimaryKeys(1))));
				final EntityExplanation record =
					readExplainedOffPageKeys(session.query(explained, EntityReference.class));
				final OrderingRank row = record.entities().getFirst().orderings().getFirst();
				assertEquals(1, row.rank());
				assertEquals(1, row.position());
				assertNull(row.lastOnPage());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, explained), 1, row);
			});
		}

		/**
		 * The next ordering's comparison accounts for the spacing gap and the earlier segment's skipped take.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Compares with the next ordering's last entity after a spacing gap and a skipped segment take")
		void shouldCompareWithTheNextOrderingWhenSpacingAndSegmentTakeSkipKeys(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query spaced = query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
					segment(orderBy(attributeNatural("score", DESC)), limit(1)),
					segment(orderBy(relevanceText()))
				)), require(page(2, 3, spacing(gap(1, "$pageNumber % 2 == 0")))));
				final EvitaResponse<EntityReference> response = session.query(
					withRankingFixtureTelemetry(spaced, explainMissingPrimaryKeys(4, 6)), EntityReference.class
				);
				assertArrayEquals(new int[]{3, 5}, response.getPrimaryKeys());
				final EntityExplanation record = readExplainedOffPageKeys(response);
				final ExplainedEntity skipped = record.entities().getFirst();
				assertEquals(4, skipped.primaryKey());
				assertEquals(0, skipped.takenBy());
				assertEquals(0, skipped.orderings().getFirst().takenBy());

				final ExplainedEntity belowPage = record.entities().getLast();
				assertEquals(6, belowPage.primaryKey());
				final OrderingRank row = belowPage.orderings().getFirst();
				assertEquals(1, row.segment());
				assertEquals(5, row.rank());
				assertNull(row.position());
				assertCapturedOffPageScore(readDefaultPolicyRanking(session, spaced), 6, row);
				final EvitaResponse<EntityReference> combined = session.query(
					withRankingFixtureTelemetry(spaced, explainMissingPrimaryKeys(4, 6), textRanking()),
					EntityReference.class
				);
				assertEquals(record, readExplainedOffPageKeys(combined));
				assertCapturedPageBoundary(readPageRanking(combined), row, 5, 4, 5);
			});
		}

		/**
		 * A plain attribute sort can have an empty collector, and a past-end strip can leave every segment unreached.
		 *
		 * @param withRanking whether to request the ranking record alongside the explanation
		 * @param evita engine holding the shared dataset
		 */
		@ParameterizedTest(name = "textRanking requested = {0}")
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATASET)
		@DisplayName("Prints only the key's state and scope when there are no relevance or segment details")
		void shouldPrintNoDetailsWhenNoRelevanceOrSegmentRan(boolean withRanking, @Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final EntityExplanation record = readExplainedOffPageKeys(session.query(query(
					collection("SegmentedText"), segmentedTextFilter(), orderBy(attributeNatural("code", DESC)),
					require(
						page(1, 2), queryTelemetry(explainMissingPrimaryKeys(1), withRanking ? textRanking() : null)
					)
				), EntityReference.class));
				final List<TextSource> sources = List.of(new TextSource(
					0, "filterBy › textMatches", "quartz ", TextSourceStatus.MATCHED, null,
					List.of(new SourceWord(0, "quartz", FulltextTermExactness.EXACT, List.of(), List.of(), List.of())),
					List.of()
				));
				assertEquals(new ExplainedEntity(
					1, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, List.of(), List.of(), sources
				), record.entities().getFirst());
				assertEquals("""
					#1 IN_RESULT_OFF_PAGE · scope LIVE
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					""", record.toString());

				final EvitaResponse<EntityReference> pastEnd = session.query(query(
					collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
						segment(orderBy(attributeNatural("score", DESC)), limit(1)),
						segment(orderBy(attributeNatural("code", DESC)))
					)), require(
						strip(20, 2), queryTelemetry(explainMissingPrimaryKeys(4), withRanking ? textRanking() : null)
					)
				), EntityReference.class);
				assertArrayEquals(new int[0], pastEnd.getPrimaryKeys());
				assertEquals(6, pastEnd.getTotalRecordCount());
				final EntityExplanation pastEndRecord = readExplainedOffPageKeys(pastEnd);
				assertEquals("""
					#4 IN_RESULT_OFF_PAGE · scope LIVE
					  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
					    word 1 "quartz": EXACT
					""", pastEndRecord.toString());
				assertEquals(new ExplainedEntity(
					4, IN_RESULT_OFF_PAGE, LIVE, null, List.of(), null, List.of(), List.of(), sources
				), pastEndRecord.entities().getFirst());
			});
		}
	}

	/**
	 * Extracts the entity explanation and verifies that all requested keys are off the page.
	 *
	 * @param response response with the requested explanation
	 * @return the root's explanation record
	 */
	@Nonnull
	private static EntityExplanation readExplainedOffPageKeys(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final EntityExplanation explanation = telemetry.getExplainedEntities();
		assertNotNull(explanation);
		assertFalse(explanation.entities().isEmpty());
		for (final ExplainedEntity key : explanation.entities()) {
			assertEquals(IN_RESULT_OFF_PAGE, key.state());
			assertNull(key.position());
		}
		return explanation;
	}

	/**
	 * Locates the single ranking record attached to the executed sort step.
	 *
	 * @param response response with ranking requested
	 * @return the sort step's ranking record
	 */
	@Nonnull
	private static RankingExplanation readPageRanking(@Nonnull EvitaResponse<?> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final List<RankingExplanation> records = new ArrayList<>(1);
		collectOffPageRankingRecords(telemetry, records);
		assertEquals(1, records.size());
		return records.getFirst();
	}

	/**
	 * Walks the telemetry tree to collect ranking records.
	 *
	 * @param step telemetry node currently visited
	 * @param records destination for ranking records found in the subtree
	 */
	private static void collectOffPageRankingRecords(
		@Nonnull QueryTelemetry step, @Nonnull List<RankingExplanation> records
	) {
		if (step.getRanking() != null) {
			records.add(step.getRanking());
		}
		for (final QueryTelemetry child : step.getSteps()) {
			collectOffPageRankingRecords(child, records);
		}
	}

	/**
	 * Reads the ranking record for the entire filtered result with one ordinary relevance ordering.
	 *
	 * @param session session that executed the explained query
	 * @param explained query whose collection and filter define the oracle result
	 * @return the ranking record covering all matching keys
	 */
	@Nonnull
	private static RankingExplanation readDefaultPolicyRanking(
		@Nonnull EvitaSessionContract session, @Nonnull Query explained
	) {
		// All these orderings use the same default policy with no weight override, so their score lanes are comparable.
		return readPageRanking(session.query(query(explained.getCollection(), explained.getFilterBy(),
			orderBy(relevanceText()), require(page(1, 20), queryTelemetry(textRanking()))), EntityReference.class));
	}

	/**
	 * Compares a ranked key's captured score with its published score in the entire filtered result.
	 *
	 * @param oracle ranking record for the same filter with a plain relevance ordering
	 * @param key primary key ranked in both records
	 * @param row off-page ordering evidence for the key
	 */
	private static void assertCapturedOffPageScore(
		@Nonnull RankingExplanation oracle, int key, @Nonnull OrderingRank row
	) {
		assertEquals(offPageTextScore(findRankedEntity(oracle, key).text()), row.score());
	}

	/**
	 * Checks the captured page comparison against the same query's ranking record and expected placement.
	 *
	 * @param oracle ranking record for the original page
	 * @param row off-page ordering evidence with the last entity it placed
	 * @param key expected key of the last entity that ordering placed on the page
	 * @param rank expected local rank of the on-page entity
	 * @param position expected global position of the on-page entity
	 */
	private static void assertCapturedPageBoundary(
		@Nonnull RankingExplanation oracle, @Nonnull OrderingRank row, int key, int rank, int position
	) {
		final RankingEntity ranked = findRankedEntity(oracle, key);
		assertEquals(row.ordering(), ranked.ordering());
		assertEquals(row.segment(), ranked.segment());
		final TextRank text = ranked.text();
		assertNotNull(text);
		assertEquals(rank, text.rank());
		assertEquals(position, ranked.position());
		assertEquals(new LastOnPage(key, text.rank(), ranked.position(), offPageTextScore(text)), row.lastOnPage());
	}

	/**
	 * Looks up a key in a ranking record, failing when the record does not contain it.
	 *
	 * @param oracle ranking record to search
	 * @param key primary key to find
	 * @return the key's entry in the record
	 */
	@Nonnull
	private static RankingEntity findRankedEntity(@Nonnull RankingExplanation oracle, int key) {
		return oracle.entities().stream().filter(it -> it.primaryKey() == key).findFirst().orElseThrow();
	}

	/**
	 * Projects the composite lanes published by the ranking record.
	 *
	 * @param text published ranking for an entity placed by relevance
	 * @return the quality and strength lanes present in both records
	 */
	@Nonnull
	private static TextScore offPageTextScore(@Nonnull TextRank text) {
		assertNotNull(text);
		return new TextScore(
			text.quality().wordsMatched(), text.quality().typoDistance(), text.quality().inexactWords(),
			text.strength().total()
		);
	}

	/** Supplies both named-key demand forms, with and without the ranking output. */
	@Nonnull
	private static List<TextMatchesOccurrenceDemand> namedKeySortDemands(@Nonnull int... keys) {
		return List.of(
			TextMatchesOccurrenceDemand.of(EXPLAINED_ENTITIES).withExplainedPrimaryKeys(keys),
			TextMatchesOccurrenceDemand.of(RANKING, EXPLAINED_ENTITIES).withExplainedPrimaryKeys(keys)
		);
	}

	/** Checks both demand forms against the ordinary query and plans the named-key-only execution for inspection. */
	@Nonnull
	private static QueryPlan namedKeyPlan(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query, @Nonnull int... keys
	) {
		final List<TextMatchesOccurrenceDemand> demands = namedKeySortDemands(keys);
		for (final TextMatchesOccurrenceDemand demand : demands) {
			assertDemandParity(evita, session, query, demand);
		}
		return QueryPlanner.planQuery(rankingContext(evita, session, query, demands.getFirst()));
	}

	/** Constructs the query that leaves some keys with and without attribute sort data beyond the first segment. */
	@Nonnull
	private static Query namedKeyAttributeSegmentQuery(int segmentLimit) {
		return query(collection("SegmentedText"), segmentedTextFilter(), orderBy(segments(
			segment(orderBy(attributeNatural("score", DESC)), limit(segmentLimit)),
			segment(orderBy(relevanceText()))
		)), require(page(1, 10)));
	}

	/** Sorts the complete independently scored vector and compares the stated rank and captured score. */
	private static void assertNamedKeyRank(
		@Nonnull SortInvocation invocation, @Nonnull NamedKeyRanking ranking, int expectedRank
	) {
		final int[] keys = invocation.input();
		final long[] composites = scoreProbe(invocation);
		final List<Integer> sorted = IntStream.range(0, keys.length)
			.filter(index -> composites[index] != 0L)
			.boxed()
			.sorted((first, second) -> {
				final int byScore = Long.compareUnsigned(composites[second], composites[first]);
				return byScore == 0 ? Integer.compare(keys[first], keys[second]) : byScore;
			})
			.map(index -> keys[index])
			.toList();
		assertEquals(expectedRank, sorted.indexOf(ranking.primaryKey()) + 1);
		assertEquals(expectedRank, ranking.localRank());
		assertEquals(composites[Arrays.binarySearch(keys, ranking.primaryKey())], ranking.composite());
	}

	/**
	 * Compares one key's rankings from two executions. Their invocations hold equal key and composite arrays that are
	 * distinct instances, which record equality would tell apart, so the arrays are compared by content.
	 *
	 * @param expected ranking captured with the ranking output requested as well
	 * @param actual ranking captured with explained entities alone
	 */
	private static void assertSameNamedKeyEvidence(@Nonnull NamedKeyRanking expected, @Nonnull NamedKeyRanking actual) {
		final OrderingInvocation a = actual.invocation();
		final OrderingInvocation b = expected.invocation();
		assertEquals(b, new OrderingInvocation(a.ordering(), a.status(), a.incomingPeak(),
			a.incomingSkipped(), a.rankable(), a.matched(), b.keys(), b.composites(),
			a.localSkipped(), a.written()));
		assertArrayEquals(b.keys(), a.keys());
		assertArrayEquals(b.composites(), a.composites());
		assertEquals(expected, new NamedKeyRanking(actual.primaryKey(), actual.ordering(), actual.segment(),
			actual.status(), b, actual.inInput(), actual.candidate(), actual.composite(),
			actual.localRank(), actual.takenBy()));
	}

	/**
	 * Compares the page placements of two separately planned executions. Their sorters are distinct instances of the
	 * same classes, which record equality would tell apart, so each sorter is compared by class.
	 *
	 * @param expected placements captured with the ranking output requested as well
	 * @param actual placements captured with explained entities alone
	 */
	private static void assertSamePlacements(
		@Nonnull List<PagePlacement> expected, @Nonnull List<PagePlacement> actual
	) {
		assertEquals(expected.size(), actual.size());
		for (int i = 0; i < expected.size(); i++) {
			final PagePlacement a = actual.get(i);
			final PagePlacement b = expected.get(i);
			assertEquals(b.sorter().sorter().getClass(), a.sorter().sorter().getClass());
			assertEquals(b.sorter(), new SorterOrigin(b.sorter().sorter(), a.sorter().origin(),
				a.sorter().referenceName(), a.sorter().ordering()));
			assertEquals(b, new PagePlacement(a.from(), a.to(), a.segment(), b.sorter(),
				a.firstPosition(), a.firstRank(), a.firstSegmentPosition()));
		}
	}

	/** Exercises query identifiers and scorer slot inputs. */
	@Nested
	@DisplayName("Planned ordering metadata")
	class PlanOccurrences {
		/**
		 * Visits each ordering and segment in the order of its actual child slots.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Numbers top-level, scoped and segmented orderings in document order")
		void shouldNumberOrderingsInDocumentOrderWhenTheyStandInScopesAndSegments(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(relevanceText(), inScope(LIVE, relevanceText()), inScope(ARCHIVED, relevanceText()),
						segments(segment(orderBy(relevanceText())), segment(orderBy(relevanceText()))),
						segments(segment(orderBy(relevanceText())), segment(orderBy(relevanceText())))));
				final List<OrderingOccurrence> orderings = rankingPlan(evita, session, query).getOrderingOccurrences();
				assertEquals(7, orderings.size());
				assertOrderingPosition(orderings, 0, null, 0);
				assertOrderingPosition(orderings, 1, null, 1, 0);
				assertOrderingPosition(orderings, 2, null, 2, 0);
				assertOrderingPosition(orderings, 3, 0, 3, 0, 0, 0);
				assertOrderingPosition(orderings, 4, 1, 3, 1, 0, 0);
				assertOrderingPosition(orderings, 5, 2, 4, 0, 0, 0);
				assertOrderingPosition(orderings, 6, 3, 4, 1, 0, 0);
				assertNull(orderings.get(0).scopes());
				assertEquals(Set.of(LIVE), orderings.get(1).scopes());
				assertEquals(Set.of(ARCHIVED), orderings.get(2).scopes());
				assertThrows(UnsupportedOperationException.class, orderings::removeFirst);
			});
		}

		/**
		 * The published ordering cannot be changed through the arrays it was built from or the ones it returns.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Detaches the ordering's positions and compares equal orderings by value")
		void shouldDetachPositionsAndCompareByValue(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final OrderingOccurrence ordering = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(relevanceText(), inScope(LIVE, relevanceText())))).getOrderingOccurrences().getLast();
				final int[] positions = {1, 0};

				final OrderingOccurrence copied = new OrderingOccurrence(ordering.id(), positions, ordering.segment(),
					ordering.scopes(), ordering.weights(), ordering.policy(), ordering.accessors(), ordering.slotKeys(),
					ordering.slotOccurrenceIds());
				positions[0] = 100;
				ordering.positions()[0] = 100;
				copied.positions()[0] = 100;

				assertArrayEquals(new int[]{1, 0}, ordering.positions());
				assertArrayEquals(new int[]{1, 0}, copied.positions());
				assertEquals(ordering, copied);
				assertEquals(ordering.hashCode(), copied.hashCode());
			});
		}

		/**
		 * Keeps the ordering id of a constraint whose translator emits no sorter.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps an empty source-free ordering ahead of a scored segment")
		void shouldKeepLaterIdsWhenASourceFreeOrderingComesFirst(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH)),
					orderBy(relevanceText(), segments(
						segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))));
				final List<OrderingOccurrence> orderings = rankingPlan(evita, session, query).getOrderingOccurrences();
				assertEquals(2, orderings.size());
				assertOrderingPosition(orderings, 0, null, 0);
				assertEquals(0, orderings.getFirst().accessors().length);
				assertEquals(0, orderings.getFirst().slotKeys().length);
				assertEquals(0, orderings.getFirst().slotOccurrenceIds().length);
				assertOrderingPosition(orderings, 1, 0, 1, 0, 0, 0);
				assertArrayEquals(new int[]{0}, orderings.getLast().slotOccurrenceIds()[0]);
			});
		}

		/**
		 * A nested reference ordering can translate its own segments using the owner's visitor.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Keeps reference ordering segments outside the owner's segment numbering")
		void shouldKeepRootIdsWhenReferenceOrderingAlsoUsesSegments(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(referenceProperty("r", segments(
						segment(orderBy(entityPrimaryKeyNatural(ASC)), limit(1)),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))), relevanceText()));
				final QueryPlan ordinary = QueryPlanner.planQuery(rankingContext(evita, session, query, null));
				assertFalse(ordinary.getSorters().isEmpty());
				final List<OrderingOccurrence> orderings = rankingPlan(evita, session, query).getOrderingOccurrences();
				assertEquals(1, orderings.size());
				assertOrderingPosition(orderings, 0, null, 1);
			});
		}

		/**
		 * Uses positional identity for repeated visits to a shared relevance instance.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Assigns different ids to two positions holding the same relevance instance")
		void shouldGiveEachSlotItsOwnIdWhenOneRelevanceTextInstanceRepeats(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final RelevanceText shared = relevanceText();
				final OrderBy order = orderBy(shared, shared);
				assertSame(order.getChildren()[0], order.getChildren()[1]);
				final List<OrderingOccurrence> orderings = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")), order))
					.getOrderingOccurrences();
				assertEquals(2, orderings.size());
				assertOrderingPosition(orderings, 0, null, 0);
				assertOrderingPosition(orderings, 1, null, 1);
			});
		}

		/**
		 * Keeps ids of equal own searches in one slot and credits a negated own search in its own slot.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Maps equal own text and negated own text to their structural scoring slots")
		void shouldResolveMainSlotsWhenFilterHasTwoSourcesAnEqualCopyAndNegatedText(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches quartz = textMatches("quartz ", inAttribute("text"));
				final TextMatches cobalt = textMatches("cobalt ", inAttribute("scopeCounter"));
				final TextMatches plain = textMatches("plain ", inAttribute("text"));
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH),
						or(quartz, cobalt, textMatches("quartz ", inAttribute("text")), not(plain))),
					orderBy(relevanceText())));
				final OrderingOccurrence ordering = plan.getOrderingOccurrences().getFirst();
				assertEquals(3, ordering.slotKeys().length);
				assertArrayEquals(new int[]{0, 2}, scoreSlots(ordering, quartz));
				assertArrayEquals(new int[]{1}, scoreSlots(ordering, cobalt));
				assertArrayEquals(new int[]{3}, scoreSlots(ordering, plain));
				assertEquals(NEGATED, plan.getTextMatchesOccurrences().occurrences().get(3).role());
			});
		}

		/**
		 * Appends predicate ids beyond every main-filter occurrence and retains predicate-relative paths.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Appends segment text ids after positive and negated main text")
		void shouldNumberSegmentPredicatesAfterEveryFilterOccurrence(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final EntityHaving first = entityHaving(or(not(textMatches("plain ")), textMatches("quartz ")));
				final Query query = query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("quartz "), not(textMatches("plain "))),
					orderBy(segments(segment(first, orderBy(relevanceText())),
						segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())))));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertEquals(2, plan.getTextMatchesOccurrences().occurrences().size());
				final OrderingOccurrences enumeration = context.getOrderingOccurrenceEnumeration();
				assertSame(enumeration, context.getOrderingOccurrenceEnumeration());
				final SegmentPredicateOccurrences predicate = enumeration.getSegmentPredicateOccurrences(0);
				assertSame(first, predicate.predicate());
				assertArrayEquals(new int[]{0, 0}, predicate.positions());
				assertEquals(List.of(2, 3), predicate.occurrences().stream().map(TextMatchesOccurrence::id).toList());
				assertTrue(predicate.occurrences().getFirst().negated());
				assertEquals(SEGMENT_PREDICATE, predicate.occurrences().getFirst().role());
				assertArrayEquals(new int[]{0, 0, 0}, predicate.occurrences().getFirst().positions());
				assertArrayEquals(new int[]{0, 1}, predicate.occurrences().getLast().positions());
				assertEquals(4, enumeration.getSegmentPredicateOccurrences(1).occurrences().getFirst().id());
			});
		}

		/**
		 * Reuses one scored predicate but resolves its local ids through a different segment on every memo hit.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Credits only the current segment when equal predicates share a memo entry")
		void shouldCreditOwnSegmentOnlyWhenTwoSegmentsShareOneMemoizedPredicate(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH)), orderBy(segments(
						segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText()), limit(1)),
						segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText()))))));
				final List<SegmentSorter> segments = plan.getSorters().stream()
					.filter(SegmentSorter.class::isInstance).map(SegmentSorter.class::cast).toList();
				assertEquals(2, segments.size());
				assertSame(predicateOf(segments.getFirst()), predicateOf(segments.getLast()));
				assertArrayEquals(new int[]{0}, plan.getOrderingOccurrences().getFirst().slotOccurrenceIds()[0]);
				assertArrayEquals(new int[]{1}, plan.getOrderingOccurrences().getLast().slotOccurrenceIds()[0]);
			});
		}

		/**
		 * The nested planner can carry segments and must keep its unbound memo value separate from the root's.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Separates bound root predicates from unbound predicates in the shared nested memo")
		void shouldKeepUnboundMemoWhenNestedPlanUsesTheSameSegmentPredicate(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query rootQuery = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH)),
					orderBy(segments(segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))));
				final QueryPlanningContext rootContext = rankingContext(evita, session, rootQuery, ACTIVE);
				final QueryPlan root = QueryPlanner.planQuery(rootContext);
				final SegmentSorter bound = assertInstanceOf(SegmentSorter.class, root.getSorters().iterator().next());
				assertEquals(1, predicateOf(bound).getTextMatchesOccurrences().occurrences().size());

				final EntityCollection collection = (EntityCollection) evita.getCatalogInstanceOrThrowException(
					TEST_CATALOG
				)
					.getCollectionForEntityOrThrowException("Item");
				final Query nestedQuery = query(rootQuery.getCollection(), rootQuery.getFilterBy(),
					orderBy(segments(
						segment(entityHaving(textMatches("quartz ")), orderBy(entityPrimaryKeyNatural(ASC))),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))));
				final EvitaRequest request = new EvitaRequest(
					nestedQuery, OffsetDateTime.now(), EntityReference.class, null
				);
				final QueryPlanningContext nestedContext =
					collection.createQueryContext(rootContext, request, rootContext.getEvitaSession());
				final QueryPlan nested = QueryPlanner.planNestedQuery(nestedContext, () -> "nested segment ordering");
				// the shared empty list is the contract: a nested plan publishes it instead of allocating a list
				assertSame(List.of(), nested.getOrderingOccurrences());
				assertSame(List.of(), nested.getSegmentOccurrences());
				assertSame(List.of(), nested.getSorterOrigins());
				assertNull(readField(QueryPlanningContext.class, nestedContext, "orderingOccurrenceEnumeration"));
				final SegmentSorter unbound = assertInstanceOf(
					SegmentSorter.class, nested.getSorters().iterator().next()
				);
				assertNotSame(predicateOf(bound), predicateOf(unbound));
				assertSame(TextMatchesOccurrences.EMPTY, predicateOf(unbound).getTextMatchesOccurrences());
			});
		}

		/**
		 * Joins the contributing main and segment filters after the equal sources collapse.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Credits an equal main and predicate search in the same slot")
		void shouldJoinMainAndSegmentIdsWhenPredicateRepeatsMainText(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches text = textMatches("quartz ");
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), text), orderBy(segments(
						segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC)))))));
				final OrderingOccurrence ordering = plan.getOrderingOccurrences().getFirst();
				assertEquals(1, ordering.accessors().length);
				assertArrayEquals(new int[]{0, 1}, scoreSlots(ordering, text));
			});
		}

		/**
		 * A nested target conjunction keeps its text ids after optimization removes its score source.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Keeps the predicate text ids when the target optimizer removes the scoring leaf")
		void shouldKeepIdWithoutSlotWhenOptimizerDropsAPredicateLeaf(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint emptyTarget = referenceHaving("r", entityHaving(and(
					textMatches("plain ", inAttribute("text")), textMatches("the and of ", inAttribute("text")))));
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH)),
					orderBy(segments(
						segment(entityHaving(or(emptyTarget, textMatches("quartz ", inAttribute("text")))),
							orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC)))
					)));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final List<TextMatchesOccurrence> occurrences =
					context.getOrderingOccurrenceEnumeration().getSegmentPredicateOccurrences(0).occurrences();
				assertEquals(List.of(0, 1, 2), occurrences.stream().map(TextMatchesOccurrence::id).toList());
				final SegmentSorter segment = assertInstanceOf(
					SegmentSorter.class, plan.getSorters().iterator().next()
				);
				final TextMatchesOccurrences bindings = predicateOf(segment).getTextMatchesOccurrences();
				final NestedBinding pruned = assertInstanceOf(NestedBinding.class, bindings.bindings(0).getFirst());
				assertTrue(FulltextScoreCombiner.findSources(pruned.formula()).isEmpty());
				final OrderingOccurrence ordering = plan.getOrderingOccurrences().getFirst();
				assertEquals(1, ordering.accessors().length);
				assertArrayEquals(new int[]{2}, ordering.slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Checks attribution when optimization prunes only part of a reference target filter.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Credits only surviving nested text in a slot that still scores")
		void shouldCreditOnlySurvivingTextWhenNestedSlotHasPrunedSiblings(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint target = referenceHaving("r", entityHaving(or(
					and(textMatches("plain "), textMatches("the and of ")), textMatches("quartz ")
				)));
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), target),
					orderBy(relevanceText(), segments(segment(entityHaving(target), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))));
				final QueryPlan plan = rankingPlan(evita, session, query);
				final TextMatchesOccurrences main = plan.getTextMatchesOccurrences();
				assertEquals(3, main.occurrences().size());
				for (int i = 0; i < 3; i++) {
					assertInstanceOf(NestedBinding.class, main.bindings(i).getFirst());
				}
				final OrderingOccurrence mainOrdering = plan.getOrderingOccurrences().getFirst();
				assertEquals(1, mainOrdering.slotKeys().length);
				final ReferencedFulltextPlace slot =
					assertInstanceOf(ReferencedFulltextPlace.class, mainOrdering.slotKeys()[0]);
				assertEquals(ReferenceTextPlaceKind.NESTED_REFERENCE_TEXT, slot.textKind());
				assertArrayEquals(new int[]{2}, mainOrdering.slotOccurrenceIds()[0]);

				final SegmentSorter segment = plan.getSorters().stream()
					.filter(SegmentSorter.class::isInstance).map(SegmentSorter.class::cast).findFirst().orElseThrow();
				final TextMatchesOccurrences predicate = predicateOf(segment).getTextMatchesOccurrences();
				assertEquals(3, predicate.occurrences().size());
				for (int i = 0; i < 3; i++) {
					assertInstanceOf(NestedBinding.class, predicate.bindings(i).getFirst());
				}
				final OrderingOccurrence segmentOrdering = plan.getOrderingOccurrences().getLast();
				assertEquals(1, segmentOrdering.slotKeys().length);
				assertArrayEquals(new int[]{2, 5}, segmentOrdering.slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Every nested position sharing the surviving preparation receives credit after pruning.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Credits both nested occurrences when their shared scorer survives")
		void shouldCreditBothPositionsWhenNestedTextSharesAScorer(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint target = referenceHaving("r", entityHaving(or(
					and(textMatches("quartz "), textMatches("the and of ")), textMatches("quartz ")
				)));
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), target),
					orderBy(relevanceText(), segments(segment(entityHaving(target), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC)))))));
				assertInstanceOf(NestedBinding.class, plan.getTextMatchesOccurrences().bindings(0).getFirst());
				assertArrayEquals(new int[]{0, 2}, plan.getOrderingOccurrences().getFirst().slotOccurrenceIds()[0]);
				assertArrayEquals(
					new int[]{0, 2, 3, 5}, plan.getOrderingOccurrences().getLast().slotOccurrenceIds()[0]
				);
			});
		}

		/**
		 * Repeated scorer positions must preserve the ordinary mapped source strength.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Preserves the composite when equal mapped scorers survive")
		void shouldKeepCompositeWhenEqualMappedScorersSurvive(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					referenceHaving("r", entityHaving(or(
						and(textMatches("quartz "), entityPrimaryKeyInSet(104)), textMatches("quartz ")
					)))), orderBy(relevanceText()));
				final QueryPlan ordinary = QueryPlanner.planQuery(rankingContext(evita, session, query, null));
				final OrderingOccurrence ordering = rankingPlan(evita, session, query).getOrderingOccurrences()
					.getFirst();
				final FulltextScoreAccessor[] ordinaryAccessors = readField(
					RelevanceTextSorter.class, ordinary.getSorters().iterator().next(), "accessors"
				);
				final int[] keys = {4};
				final long[] expected = ordinaryAccessors[0].getFulltextScores(keys, ordering.weights()).composites();
				assertTrue(expected[0] != 0);
				assertArrayEquals(
					expected, ordering.accessors()[0].getFulltextScores(keys, ordering.weights()).composites()
				);
				assertArrayEquals(new int[]{0, 1}, ordering.slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Both owners reach the same target. Only the wider occurrence can supply the archived ordering.
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Keeps the archived owner's mapped score in either branch order")
		void shouldKeepMappedScoresWhenOwnerScopesOverlap(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint target = referenceHaving("r", entityHaving(textMatches("quartz ")));
				final FilterConstraint narrow = inScope(LIVE, target);
				for (final int widePosition : new int[]{0, 1}) {
					final Query query = query(collection("ScopedMappedText"),
						filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
							widePosition == 0 ? or(target, narrow) : or(narrow, target)),
						orderBy(inScope(ARCHIVED, relevanceText()), relevanceText()));
					assertReferencePages(session, query);
					final List<OrderingOccurrence> orderings = rankingPlan(evita, session, query)
						.getOrderingOccurrences();
					assertEquals(1, orderings.getFirst().accessors().length);
					assertArrayEquals(new int[]{widePosition}, orderings.getFirst().slotOccurrenceIds()[0]);
					assertArrayEquals(new int[]{0, 1}, orderings.getLast().slotOccurrenceIds()[0]);
					final OrderingOccurrence all = orderings.getLast();
					final long[] scores = all.accessors()[0].getFulltextScores(new int[]{1, 2}, all.weights())
						.composites();
					assertTrue(scores[0] != 0);
					assertEquals(scores[0], scores[1]);
					assertRankingDemandParity(evita, session, query);
				}
			});
		}

		/** Checks the winning owner and the complete order both with and without a ranking explanation. */
		private static void assertReferencePages(@Nonnull EvitaSessionContract session, @Nonnull Query query) {
			for (final int size : new int[]{1, 2}) {
				final Query pageQuery = query(query.getCollection(), query.getFilterBy(), query.getOrderBy(),
					require(page(1, size)));
				final List<EntityReference> owners = session.query(pageQuery, EntityReference.class).getRecordData();
				assertEquals(List.of(2, 1).subList(0, size),
					owners.stream().map(EntityReference::getPrimaryKey).toList());
				assertEquals(owners, session.query(
					withRankingFixtureTelemetry(pageQuery, textRanking()), EntityReference.class
				).getRecordData());
			}
		}

		/**
		 * The LIVE analyzer joins the words. Including ARCHIVED changes the common split to two words,
		 * so the two visits to LIVE must each score the owner matched by their own preparation.
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Scores both direct reference preparations in either branch order")
		void shouldKeepDirectScoresWhenOwnerScopesChangeTheSplit(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint target = referenceHaving("r", textMatches("bright-winter "));
				final FilterConstraint narrow = inScope(LIVE, target);
				for (final FilterConstraint filter : List.of(or(narrow, target), or(target, narrow))) {
					final Query query = query(collection("SplitReferenceText"),
						filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), filter),
						orderBy(relevanceText()));
					assertReferencePages(session, query);
					final OrderingOccurrence order = rankingPlan(evita, session, query).getOrderingOccurrences()
						.getFirst();
					assertEquals(1, order.accessors().length);
					assertArrayEquals(new int[]{0, 1}, order.slotOccurrenceIds()[0]);
					final long[] scores = order.accessors()[0].getFulltextScores(new int[]{1, 2}, order.weights())
						.composites();
					assertTrue(scores[0] != 0 && scores[1] != 0);
					assertRankingDemandParity(evita, session, query);
				}
			});
		}

		/**
		 * Query-wide parity is even at the second position, whose reference-body mask is empty.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Credits only the contributing direct registration when negation crosses the reference boundary")
		void shouldCreditOnlyContributingDirectRegistrationWhenNegationCrossesReference(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches text = textMatches("quartz ");
				final Query query = query(collection("ScopedMappedText"),
					filterBy(entityLocaleEquals(Locale.ENGLISH),
						or(referenceHaving("r", text), not(referenceHaving("r", not(text))))),
					orderBy(relevanceText()));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final EntitySchemaContract schema = context.getSchema();
				assertInstanceOf(ReducedEntityIndex.class, context.resolvePartitionsOfTargetForRead(
					schema, schema.getReferenceOrThrowException("r"), LIVE, 104
				)[0]);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertRankingDemandParity(evita, session, query);
				assertTrue(
					plan.getTextMatchesOccurrences().occurrences().stream().noneMatch(TextMatchesOccurrence::negated)
				);
				assertFalse(plan.getTextMatchesOccurrences().bindings(1).isEmpty());
				final OrderingOccurrence ordering = plan.getOrderingOccurrences().getFirst();
				assertEquals(1, ordering.accessors().length);
				assertArrayEquals(new int[]{0}, ordering.slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Ordinary mapped registrations keep their baseline fields and no published scorer provenance.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Keeps ordinary mapped source registrations at their original shape")
		void shouldKeepOrdinaryMappedRegistrationShapeWhenRankingIsDisabled(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("ScopedMappedText"),
					filterBy(entityLocaleEquals(Locale.ENGLISH),
						referenceHaving("r", entityHaving(textMatches("quartz ")))),
					orderBy(relevanceText()));
				final QueryPlan plan = QueryPlanner.planQuery(rankingContext(evita, session, query, null));
				assertInstanceOf(RelevanceTextSorter.class, plan.getSorters().iterator().next());
				assertSame(TextMatchesOccurrences.EMPTY, plan.getTextMatchesOccurrences());
				// the shape is the contract: ranking provenance travels beside an ordinary registration,
				// never inside it
				final Class<?> registration = Arrays.stream(FilterByVisitor.class.getDeclaredClasses())
					.filter(type -> type.getSimpleName().equals("ReferencedFulltextScores")).findFirst().orElseThrow();
				assertEquals(List.of("place", "scope", "accessor"),
					Arrays.stream(registration.getRecordComponents()).map(RecordComponent::getName).toList());
			});
		}

		/**
		 * Ordinary nested plans allocate the target result without any ranking provenance.
		 */
		@Test
		@Tag(REFERENCE)
		@DisplayName("Keeps the nested target result at its index and formula")
		void shouldKeepNestedTargetResultFreeOfRankingProvenance() {
			assertEquals(List.of("globalIndex", "filter"),
				Arrays.stream(GlobalIndexAndFormula.class.getRecordComponents())
				.map(RecordComponent::getName).toList());
		}

		/**
		 * A target that index selection planned and memoized is bound for ranking without being planned again.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Plans a memoized nested target once when ranking is requested")
		void shouldPlanNestedTargetOnceWhenRankingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("ScopedMappedText"), filterBy(entityLocaleEquals(Locale.ENGLISH),
						referenceHaving("r", entityHaving(textMatches("quartz ")))),
					orderBy(relevanceText()), require(queryTelemetry()));
				final IndexActivity target = ((EntityCollection) evita.getCatalogInstanceOrThrowException(TEST_CATALOG)
					.getCollectionForEntityOrThrowException("ItemBlock")).getGlobalIndex().getActivity();
				assertNotNull(target);

				final QueryTelemetry ordinaryTelemetry = QueryTelemetry.root(QueryPhase.OVERALL);
				final long beforeOrdinary = target.getQueryCount();
				QueryPlanner.planQuery(rankingContext(evita, session, query, null, ordinaryTelemetry));
				final long ordinaryBuilds = target.getQueryCount() - beforeOrdinary;
				final QueryTelemetry rankedTelemetry = QueryTelemetry.root(QueryPhase.OVERALL);
				final long beforeRanked = target.getQueryCount();
				final QueryPlan ranked =
					QueryPlanner.planQuery(rankingContext(evita, session, query, ACTIVE, rankedTelemetry));
				final long rankedBuilds = target.getQueryCount() - beforeRanked;

				final List<String> rankedSteps = stepPaths(rankedTelemetry);
				assertEquals(1, rankedSteps.stream()
					.filter(step -> step.endsWith(QueryPhase.PLANNING_NESTED_QUERY.name()))
					.count(), rankedSteps::toString);
				assertEquals(stepPaths(ordinaryTelemetry), rankedSteps);
				assertEquals(1, ordinaryBuilds);
				assertEquals(ordinaryBuilds, rankedBuilds, "the nested target plan must be built once");
				assertArrayEquals(new int[]{0}, ranked.getOrderingOccurrences().getFirst().slotOccurrenceIds()[0]);
				assertRankingDemandParity(evita, session, query);
			});
		}

		/**
		 * An archived row with no locale text index has an empty preparation and supplies no direct scorer.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Credits only the scope whose direct text preparation supplied the scorer")
		void shouldKeepEmptyScopeOutOfDirectSlotWhenEqualTextScoresInAnotherScope(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches text = textMatches("quartz ", inAttribute("text"));
				final Query query = query(collection("ScopedReferenceText"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
						or(inScope(LIVE, referenceHaving("r", text)), inScope(ARCHIVED, referenceHaving("r", text)))),
					orderBy(inScope(ARCHIVED, relevanceText()), relevanceText()));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				assertNotNull(
					context.getGlobalEntityIndexIfExists(LIVE).orElseThrow().getFulltextIndex(Locale.ENGLISH)
				);
				assertNull(
					context.getGlobalEntityIndexIfExists(ARCHIVED).orElseThrow().getFulltextIndex(Locale.ENGLISH)
				);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final TextMatchesOccurrences.ScopeBinding archived = assertInstanceOf(
					TextMatchesOccurrences.ScopeBinding.class, plan.getTextMatchesOccurrences().bindings(1).getFirst()
				);
				assertEquals(ARCHIVED, archived.scope());
				assertSame(EmptyFormula.INSTANCE, archived.formulas().getFirst());
				assertArrayEquals(new int[0], plan.getOrderingOccurrences().getFirst().slotOccurrenceIds()[0]);
				assertArrayEquals(new int[]{0}, plan.getOrderingOccurrences().getLast().slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Resolves direct, entity and group text keys separately in both filter domains.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Credits the matching reference routes and excludes odd-negated direct text")
		void shouldResolveReferenceSlotsWhenTextIsInReferenceBodyOrTarget(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches text = textMatches("quartz ", inAttribute("text"));
				final TextMatches negated = textMatches("cobalt ", inAttribute("text"));
				final FilterConstraint choices = or(
					referenceHaving("r", text), referenceHaving("r", entityHaving(text)),
					referenceHaving("grouped", groupHaving(text)), referenceHaving("r", not(negated)));
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), choices), orderBy(relevanceText(), segments(
						segment(entityHaving(choices), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC)))
					))));
				assertEquals(NEGATED, plan.getTextMatchesOccurrences().occurrences().get(3).role());
				assertReferenceSlots(plan.getOrderingOccurrences().getFirst(), text, negated, false);
				assertReferenceSlots(plan.getOrderingOccurrences().getLast(), text, negated, true);
			});
		}

		/**
		 * Verifies that the counterpart rewrite registered the same owner-side reference hop the occurrence names.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Resolves a nested text slot when the bidirectional rewrite supplies its accessor")
		void shouldResolveNestedSlotWhenReferenceIsRewrittenBidirectionally(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan plan = rankingPlan(evita, session, query(collection("LinkedOwner"),
					filterBy(
						entityLocaleEquals(Locale.ENGLISH),
						referenceHaving("linked", entityHaving(textMatches("amber ")))
					),
					orderBy(relevanceText())));
				assertFalse(
					FormulaFinder.find(plan.getFilter(), ReferencedOwnerExistenceFormula.class, LookUp.DEEP).isEmpty()
				);
				final OrderingOccurrence ordering = plan.getOrderingOccurrences().getFirst();
				assertEquals(1, ordering.slotKeys().length);
				final ReferencedFulltextPlace key = assertInstanceOf(
					ReferencedFulltextPlace.class, ordering.slotKeys()[0]
				);
				assertEquals("linked", key.referenceName());
				assertEquals(plan.getTextMatchesOccurrences().occurrences().getFirst().route()
					.getFirst().referenceName(),
					key.referenceName());
				assertArrayEquals(new int[]{0}, ordering.slotOccurrenceIds()[0]);
			});
		}

		/**
		 * Two scopes can supply one structural slot, with a different set of occurrence ids per ordering.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Filters equal text copies by the ordering's ranked scope")
		void shouldDropOtherScopeCopyWhenOrderingIsInScope(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final TextMatches text = textMatches("quartz ", inAttribute("text"));
				final QueryPlan plan = rankingPlan(evita, session, query(collection("Item"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
						inScope(LIVE, text), inScope(ARCHIVED, text)),
					orderBy(inScope(LIVE, relevanceText()), relevanceText())));
				assertArrayEquals(new int[]{0}, scoreSlots(plan.getOrderingOccurrences().getFirst(), text));
				assertArrayEquals(new int[]{0, 1}, scoreSlots(plan.getOrderingOccurrences().getLast(), text));
			});
		}

		/**
		 * An empty-index check may translate sorters without publishing any ordering metadata.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Publishes the shared empty ordering list after empty index selection")
		void shouldPublishNoOrderingsWhenIndexSelectionIsEmpty(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("quartz "), referenceHaving("r", entityPrimaryKeyInSet(999))),
					orderBy(relevanceText()));
				final QueryPlan plan = rankingPlan(evita, session, query);
				assertTrue(plan.getTextMatchesOccurrences().isEmptyIndexSelection());
				// the shared empty list is the contract: an empty plan publishes it instead of allocating a list
				assertSame(List.of(), plan.getOrderingOccurrences());
				assertSame(List.of(), plan.getSegmentOccurrences());
				assertSame(List.of(), plan.getSorterOrigins());
			});
		}

		/**
		 * The empty-index check preserves neither a segment predicate nor an active ordering registry.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Leaves the segment predicate out of the empty-index check's memo")
		void shouldLeavePredicateOutOfMemoWhenRegistryIsDisabled(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final FilterConstraint target = referenceHaving("r", entityHaving(textMatches("quartz ")));
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					referenceHaving("r", entityPrimaryKeyInSet(999))),
					orderBy(segments(segment(entityHaving(target), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertTrue(plan.getTextMatchesOccurrences().isEmptyIndexSelection());
				assertNull(readField(QueryPlanningContext.class, context, "internalCache"));
				assertSame(List.of(), plan.getOrderingOccurrences());
			});
		}

		/**
		 * The isolated verification plan retains an unbound predicate while the executed plan keeps its bindings.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps the key-free verification predicate unbound in its own memo")
		void shouldKeepSeparatePredicateMemoWhenCachedVariantsAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH), entityPrimaryKeyBetween(1, 7)),
					orderBy(segments(segment(entityHaving(textMatches("quartz ")), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))),
					require(page(1, 4), debug(VERIFY_POSSIBLE_CACHING_TREES)));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				assertTrue(context.isFormulaSharingVerificationRequired());
				final QueryPlan plan = QueryPlanner.planQuery(context);
				final SegmentSorter segment = assertInstanceOf(
					SegmentSorter.class, plan.getSorters().iterator().next()
				);
				final ScoredFilterFormula bound = predicateOf(segment);
				assertEquals(1, bound.getTextMatchesOccurrences().occurrences().size());
				assertEquals(List.of(bound), scoredPredicatesInMemo(context));
				final QueryPlanningContext sibling = context.createVerificationSibling();
				final QueryPlan baseline = QueryPlanner.planQuery(sibling);
				final ScoredFilterFormula unbound = predicateOf(
					assertInstanceOf(SegmentSorter.class, baseline.getSorters().iterator().next())
				);
				assertEquals(List.of(unbound), scoredPredicatesInMemo(sibling));
				assertNotSame(bound, unbound);
				assertSame(TextMatchesOccurrences.EMPTY, unbound.getTextMatchesOccurrences());
			});
		}

	}

	/** Exercises capture at real sorter invocations. */
	@Nested
	@DisplayName("Executed ordering invocations")
	class CaptureInvocations {
		/**
		 * Requests ranking for a filter whose subtraction contains the same memoized search twice.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Preserves membership, order and scores when an equal search is subtracted")
		void shouldPreserveResultsWhenEqualSearchIsSubtracted(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertRankingDemandParity(evita, session, query(collection("Item"),
					filterBy(entityLocaleEquals(Locale.ENGLISH),
						or(and(textMatches("quartz "), not(textMatches("quartz "))), entityPrimaryKeyInSet(5, 6))),
					orderBy(relevanceText()), require(page(1, 10))));
			});
		}

		/**
		 * Compares ranked pages and composites for own, scoped, composed, direct and mapped text sources.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Preserves ranking across the fulltext fixture queries")
		void shouldPreserveRankingAcrossFixtureQueries(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final Query query : rankingFixtureQueries()) {
					assertRankingDemandParity(evita, session, query);
				}
			});
		}

		/**
		 * Re-scores the exact executed input and checks the captured window against the written page.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Captures the scored slice, ranks and global positions from the first page")
		void shouldCaptureTheSortersSliceWhenOneOrderingRanks(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Scopes"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH),
						or(
							textMatches("quartz ", inAttribute("text")),
							textMatches("quartz ", inAssociatedData("text"))
						)),
					orderBy(relevanceText(associatedDataWeight("text", BigDecimal.valueOf(3)))), require(page(1, 2)));
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(1, observed.size());
				final RankingCollector collector = observed.getFirst().context().queryContext().getRankingCollector();
				final OrderingInvocation invocation = collector.getInvocations().getFirst();
				assertEquals(RANKED, collector.getStatus(0));
				assertCapturedPrefix(plan, response, observed.getFirst(), invocation);
				assertEquals(4, invocation.matched());
				assertEquals(2, invocation.keys().length);
				assertLocalRanks(invocation, new int[]{1, 2}, new int[]{1, 2});
			});
		}

		/**
		 * A complete ranked prefix must survive creation of the bitmap of remaining keys.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Preserves score order and alignment when selected keys span bitmap containers")
		void shouldKeepSelectedKeysAlignedWhenRanksCrossBitmapContainers(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("WideKeys"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					or(textMatches("quartz cobalt "), entityPrimaryKeyInSet(1, 3))),
					orderBy(relevanceText()), require(page(1, 3)));
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(1, observed.size());
				assertArrayEquals(new int[]{65_537, 1, 3},
					response.getRecordData().stream().mapToInt(EntityReference::getPrimaryKey).toArray());
				final OrderingInvocation invocation = observed.getFirst().context().queryContext().getRankingCollector()
					.getInvocations().getFirst();
				assertCapturedPrefix(plan, response, observed.getFirst(), invocation);
			});
		}

		/**
		 * The scorer hands over its entire prefix through the selected window, including the offset.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Keeps skipped composites and continues local and global ranks on a later page")
		void shouldContinueRanksAndPositionsWhenPageIsNotFirst(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Scopes"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(relevanceText()), require(page(2, 2)));
				final QueryPlan plan = rankingPlan(evita, session, query);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(1, observed.size());
				final OrderingInvocation invocation = observed.getFirst().context().queryContext().getRankingCollector()
					.getInvocations().getFirst();
				assertCapturedPrefix(plan, response, observed.getFirst(), invocation);
				assertEquals(2, invocation.localSkipped());
				assertLocalRanks(invocation, new int[]{3, 4}, new int[]{3, 4});
			});
		}

		/**
		 * A later segment receives global skip counts, while the selection keeps its own locally skipped keys.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Combines prior and local skips when a later segment writes the first page key")
		void shouldCountSkippedBeforeAndWithinWhenPageStartsInSecondSorter(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan plan = rankingPlan(evita, session, segmentPage(require(strip(2, 1))));
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(2, observed.size());
				final List<OrderingInvocation> invocations = observed.getFirst().context().queryContext()
					.getRankingCollector().getInvocations();
				assertEquals(2, invocations.size());
				for (int i = 0; i < observed.size(); i++) {
					assertCapturedPrefix(plan, response, observed.get(i), invocations.get(i));
				}
				final OrderingInvocation first = invocations.getFirst();
				assertEquals(1, first.localSkipped());
				assertEquals(0, first.written());
				final OrderingInvocation second = invocations.getLast();
				assertEquals(1, second.incomingSkipped());
				assertEquals(1, second.localSkipped());
				assertLocalRanks(second, new int[]{2}, new int[]{3});
				assertFalse(Arrays.stream(observed.getLast().input()).anyMatch(key -> key == first.keys()[0]));
			});
		}

		/**
		 * A later writer keeps its local ranks while its global positions follow the earlier writer.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Offsets global positions by keys already written by a preceding segment")
		void shouldContinueGlobalPositionsWhenEarlierSorterWroteKeys(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan plan = rankingPlan(evita, session, segmentPage(require(page(1, 2))));
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(2, observed.size());
				final List<OrderingInvocation> invocations = observed.getLast().context().queryContext()
					.getRankingCollector().getInvocations();
				assertEquals(2, invocations.size());
				assertCapturedPrefix(plan, response, observed.getLast(), invocations.getLast());
				assertEquals(1, invocations.getLast().incomingPeak());
				assertLocalRanks(invocations.getLast(), new int[]{1}, new int[]{2});
			});
		}

		/**
		 * Distinguishes the exhausted window, empty input, excluded scopes and zero-score outcomes.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports the four invocation statuses that produce no ranked prefix")
		void shouldReportStatusWhenOrderingCannotRank(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query exhausted = query(collection("Scopes"),
					filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ")),
					orderBy(segments(segment(orderBy(entityPrimaryKeyNatural(ASC), relevanceText()), limit(1)),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))), require(page(1, 3)));
				final QueryPlan exhaustedPlan = rankingPlan(evita, session, exhausted);
				verifyRecordedStatus(exhaustedPlan, observeRanking(exhaustedPlan), NO_WINDOW);

				final Query outsideScope = query(collection("Scopes"), filterBy(scope(LIVE, ARCHIVED),
					entityLocaleEquals(Locale.ENGLISH), entityPrimaryKeyInSet(3), textMatches("quartz ")),
					orderBy(inScope(LIVE, relevanceText())), require(page(1, 1)));
				final QueryPlan outsideScopePlan = rankingPlan(evita, session, outsideScope);
				verifyRecordedStatus(outsideScopePlan, observeRanking(outsideScopePlan), NOTHING_IN_SCOPE);

				final Query noMatches = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					or(textMatches("quartz ", inAttribute("text")), entityPrimaryKeyInSet(5, 6))),
					orderBy(segments(segment(entityHaving(entityPrimaryKeyInSet(5, 6)), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))), require(page(1, 2)));
				final QueryPlan noMatchesPlan = rankingPlan(evita, session, noMatches);
				verifyRecordedStatus(noMatchesPlan, observeRanking(noMatchesPlan), NONE_MATCHED);

				final Query query = query(collection("Scopes"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("quartz ")), orderBy(relevanceText()), require(page(1, 1)));
				final QueryPlan emptyInputPlan = rankingPlan(evita, session, query);
				final List<SortInvocation> emptyInput = observeRanking(emptyInputPlan);
				feedEmptyInput(emptyInputPlan);
				verifyRecordedStatus(emptyInputPlan, emptyInput, NO_CANDIDATES);
				final RankingCollector collector = emptyInput.getFirst().context().queryContext().getRankingCollector();
				final List<PagePlacement> placements = collector.getPlacements();
				assertEquals(1, placements.size());
				assertSame(emptyInputPlan.getSorterOrigins().getLast(), placements.getFirst().sorter(),
					"The fallback must use its reserved origin after the planned sorter list");
			});
		}

		/**
		 * Keeps the planned-only outcomes when an earlier segment fills the page or the strip starts past the result.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves later orderings unreached and skips the whole chain past the total")
		void shouldReportNotReachedWhenEarlierSegmentFillsThePage(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final QueryPlan plan = rankingPlan(evita, session, segmentPage(require(page(1, 1))));
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				final EvitaResponse<EntityReference> response = plan.execute();
				assertEquals(1, observed.size());
				final RankingCollector collector = observed.getFirst().context().queryContext().getRankingCollector();
				assertEquals(NO_TEXT_SOURCE, collector.getStatus(0));
				assertEquals(RANKED, collector.getStatus(1));
				assertEquals(NOT_REACHED, collector.getStatus(2));
				assertEquals(1, collector.getInvocations().size());
				assertCapturedPrefix(plan, response, observed.getFirst(), collector.getInvocations().getFirst());

				final QueryPlan pastTotal = rankingPlan(evita, session, segmentPage(require(strip(100, 1))));
				final List<SortInvocation> neverInvoked = new ArrayList<>();
				probeRankingPlan(pastTotal, neverInvoked);
				final EvitaResponse<EntityReference> empty = pastTotal.execute();
				assertTrue(empty.getRecordData().isEmpty());
				assertTrue(neverInvoked.isEmpty());
			});
		}

		/**
		 * The chain reaches a segment with the page still open, but its predicate selects none of the keys it receives.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Reports no candidates for an ordering whose segment predicate selects nothing")
		void shouldReportNoCandidatesWhenSegmentPredicateSelectsNothing(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					or(textMatches("quartz ", inAttribute("text")), entityPrimaryKeyInSet(5, 6))),
					orderBy(segments(segment(entityHaving(entityPrimaryKeyInSet(999)), orderBy(relevanceText())),
						segment(orderBy(entityPrimaryKeyNatural(ASC))))),
					require(page(1, 2)));
				final QueryPlan plan = rankingPlan(evita, session, query);
				final QueryExecutionContext[] executed = new QueryExecutionContext[1];
				writeField(QueryPlan.class, plan, "sorters", plan.getSorters().stream().map(
					sorter -> (Sorter) (context, result, skipped) -> {
						executed[0] = context.queryContext();
						return sorter.sortAndSlice(context, result, skipped);
					}).toList());

				final EvitaResponse<EntityReference> response = plan.execute();

				assertEquals(
					List.of(1, 5), response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList()
				);
				final RankingCollector collector = executed[0].getRankingCollector();
				assertEquals(NO_CANDIDATES, collector.getStatus(0));
				final OrderingInvocation invocation = collector.getInvocations().getFirst();
				assertEquals(new OrderingInvocation(
					0, NO_CANDIDATES, 0, 0, 0, 0, invocation.keys(), invocation.composites(), 0, 0
				), invocation);
				assertEquals(0, invocation.keys().length);
				assertEquals(0, invocation.composites().length);
				assertRankingDemandParity(evita, session, query);
			});
		}

		/**
		 * Verification and later real executions share the planned sorter but each real run gets its own capture.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@Tag(REFERENCE)
		@DisplayName("Captures only real executions when debug verification also runs the sorters")
		void shouldCaptureOnlyTheExecutedPlanWhenAlternativesAreVerified(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query query = query(collection("LinkedOwner"), filterBy(entityLocaleEquals(Locale.ENGLISH),
					textMatches("amber "), referenceHaving("linked", entityPrimaryKeyInSet(1)),
					entityPrimaryKeyBetween(1, 2)),
					orderBy(relevanceText()),
					require(page(1, 1), debug(VERIFY_ALTERNATIVE_INDEX_RESULTS, VERIFY_POSSIBLE_CACHING_TREES)));
				final QueryPlanningContext context = rankingContext(evita, session, query, ACTIVE);
				final IndexSelectionVisitor selection = new IndexSelectionVisitor(context);
				selection.visit(query.getFilterBy());
				assertEquals(2, selection.getTargetIndexes().stream()
					.filter(TargetIndexes::isEligibleForSeparateQueryPlan)
					.count());
				final QueryPlan plan = QueryPlanner.planQuery(context);
				assertFalse(
					FormulaFinder.find(plan.getFilter(), EntityPrimaryKeyRangeFormula.class, LookUp.DEEP).isEmpty()
				);
				final List<SortInvocation> observed = new ArrayList<>();
				probeRankingPlan(plan, observed);
				plan.execute(RandomUtils.getFrozenRandom());
				assertEquals(1, observed.size());
				final QueryExecutionContext dryRun = observed.removeFirst().context().queryContext();
				assertTrue(dryRun.isDryRun());
				assertNull(dryRun.getRankingCollector());

				final EvitaResponse<EntityReference> first = plan.execute();
				final EvitaResponse<EntityReference> second = plan.execute();
				assertEquals(2, observed.size());
				final RankingCollector firstCapture = observed.getFirst().context()
					.queryContext().getRankingCollector();
				final RankingCollector secondCapture = observed.getLast().context()
					.queryContext().getRankingCollector();
				assertNotSame(firstCapture, secondCapture);
				assertEquals(1, firstCapture.getInvocations().size());
				assertEquals(1, secondCapture.getInvocations().size());
				assertCapturedPrefix(plan, first, observed.getFirst(), firstCapture.getInvocations().getFirst());
				assertCapturedPrefix(plan, second, observed.getLast(), secondCapture.getInvocations().getFirst());
			});
		}

		/**
		 * Ordinary and telemetry-only requests use the same inert ranking state.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Leaves ranking inactive with ordinary, telemetry, plan and occurrence-only requests")
		void shouldDoNoRankingWorkWhenRankingIsNotRequested(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(page(1, 5))), null), "ordinary request"
				);
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(queryTelemetry())), null), "telemetry"
				);
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(queryTelemetry(plan()))), null), "telemetry plan"
				);
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(textRanking())), null), "standalone ranking"
				);
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(queryTelemetry(), textRanking())), null),
					"ranking beside telemetry"
				);
				assertRankingInactive(
					rankingContext(evita, session, segmentPage(require(page(1, 5))),
						TextMatchesOccurrenceDemand.of(OCCURRENCE_FORMULAS)),
					"occurrence-only demand"
				);
			});
		}

	}

	/** Exercises ranking capture through the request resolved by root planning. */
	@Nested
	@DisplayName("Asked for in the query")
	class AskedForInTheQuery {

		/**
		 * Compares request-driven capture with injected demand and compares execution with ordinary telemetry.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@Tag(REFERENCE)
		@UseDataSet(DATASET)
		@DisplayName("Captures the same ranking for public requests as for injected demand")
		void shouldCaptureRankingWhenQueryAsksForTextRanking(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				for (final Query shape : rankingFixtureQueries()) {
					final QueryPlan injected = rankingPlan(evita, session, shape);
					final List<SortInvocation> injectedSorts = new ArrayList<>();
					probeRankingPlan(injected, injectedSorts);
					final EvitaResponse<EntityReference> injectedResponse = injected.execute();
					final List<OrderingInvocation> expected = capturedRankingInvocations(injectedSorts, shape);
					// The composition fixture has no quartz hits and skips sorting.
					assertEquals(injectedResponse.getTotalRecordCount() == 0, expected.isEmpty(), shape::toString);
					final Query ordinaryQuery = withRankingFixtureTelemetry(shape);
					for (final Query requested : List.of(
						withRankingFixtureTelemetry(shape, textRanking()),
						withRankingFixtureTelemetry(shape, textMatching(), textRanking())
					)) {
						final QueryPlan ranked = QueryPlanner.planQuery(
							rankingContext(evita, session, requested, null)
						);
						assertSameOrderingOccurrences(injected, ranked);
						final QueryPlan ordinary = QueryPlanner.planQuery(
							rankingContext(evita, session, ordinaryQuery, null)
						);
						final List<SortInvocation> rankedSorts = assertRankingDemandParity(ordinary, ranked);
						assertEquals(injectedSorts.size(), rankedSorts.size(), requested::toString);
						final List<OrderingInvocation> actual = capturedRankingInvocations(rankedSorts, requested);
						assertEquals(expected.size(), actual.size(), requested::toString);
						for (int i = 0; i < expected.size(); i++) {
							final OrderingInvocation before = expected.get(i);
							final OrderingInvocation after = actual.get(i);
							assertArrayEquals(before.keys(), after.keys(), requested::toString);
							assertEquals(before.localSkipped(), after.localSkipped(), requested::toString);
							assertEquals(before.written(), after.written(), requested::toString);
						}
					}
				}
			});
		}

		/**
		 * Checks that ranking on its own prepares the evidence needed to describe text sources.
		 *
		 * @param evita engine holding the shared dataset
		 */
		@Test
		@UseDataSet(DATASET)
		@DisplayName("Collects preparation evidence for ranking even without text matching telemetry")
		void shouldCollectPreparationEvidenceWhenOnlyRankingIsRequested(@Nonnull Evita evita) {
			evita.queryCatalog(TEST_CATALOG, session -> {
				final Query own = rankingFixtureQueries().getFirst();
				final QueryPlanningContext ranking = rankingContext(
					evita, session, withRankingFixtureTelemetry(own, textRanking()), null
				);
				QueryPlanner.planQuery(ranking);
				final Map<?, ?> evidence = readField(
					QueryPlanningContext.class, ranking, "fulltextPreparationEvidence"
				);
				assertNotNull(evidence);
				assertFalse(evidence.isEmpty());

				final QueryPlanningContext ordinary = rankingContext(
					evita, session, withRankingFixtureTelemetry(own), null
				);
				QueryPlanner.planQuery(ordinary);
				assertNull(readField(QueryPlanningContext.class, ordinary, "fulltextPreparationEvidence"));
			});
		}
	}

	/**
	 * Supplies own, direct and mapped reference, scoped, composed and segmented ranking queries.
	 *
	 * @return the five ranking fixture queries with their page requirements
	 */
	@Nonnull
	private static List<Query> rankingFixtureQueries() {
		final FilterConstraint quartz = textMatches("quartz ");
		final FilterConstraint direct = referenceHaving("r", textMatches("quartz ", inAttribute("text")));
		final FilterConstraint mapped = referenceHaving("r", entityHaving(quartz));
		return List.of(
			query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), quartz),
				orderBy(relevanceText()), require(page(1, 3))),
			query(collection("Item"), filterBy(entityLocaleEquals(Locale.ENGLISH), or(direct, mapped)),
				orderBy(relevanceText()), require(page(1, 4))),
			query(collection("Scopes"), filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), quartz),
				orderBy(inScope(ARCHIVED, relevanceText()), relevanceText()), require(page(1, 4))),
			query(collection("PlaceOwner"), filterBy(entityLocaleEquals(Locale.ENGLISH), quartz),
				orderBy(relevanceText()), require(page(1, 4))),
			segmentPage(require(strip(2, 1)))
		);
	}

	/**
	 * Appends telemetry to a fixture query while retaining its page or strip.
	 *
	 * @param query fixture query with a require container
	 * @param parts direct parts of the telemetry request
	 * @return the same fixture query with the telemetry request appended
	 */
	@Nonnull
	private static Query withRankingFixtureTelemetry(
		@Nonnull Query query, @Nonnull QueryTelemetryRequireConstraint... parts
	) {
		final RequireConstraint[] existing = query.getRequire().getChildren();
		final RequireConstraint[] requirements = Arrays.copyOf(existing, existing.length + 1);
		requirements[existing.length] = queryTelemetry(parts);
		return query(query.getCollection(), query.getFilterBy(), query.getOrderBy(), require(requirements));
	}

	/**
	 * Compares ordering ids, paths, segment and scope assignments, overrides and slot bindings across plans.
	 *
	 * @param injected plan produced with explicit ranking demand
	 * @param ranked plan produced from the public ranking request
	 */
	private static void assertSameOrderingOccurrences(@Nonnull QueryPlan injected, @Nonnull QueryPlan ranked) {
		final Query query = ranked.getSourceQuery();
		final List<OrderingOccurrence> expected = injected.getOrderingOccurrences();
		final List<OrderingOccurrence> actual = ranked.getOrderingOccurrences();
		assertEquals(expected.size(), actual.size(), query::toString);
		for (int i = 0; i < expected.size(); i++) {
			final OrderingOccurrence before = expected.get(i);
			final OrderingOccurrence after = actual.get(i);
			assertEquals(before.id(), after.id(), query::toString);
			assertArrayEquals(before.positions(), after.positions(), query::toString);
			assertEquals(before.segment(), after.segment(), query::toString);
			assertEquals(before.scopes(), after.scopes(), query::toString);
			assertEquals(before.weights(), after.weights(), query::toString);
			assertArrayEquals(before.slotOccurrenceIds(), after.slotOccurrenceIds(), query::toString);
		}
	}

	/**
	 * Checks that every observed sorter invocation has the collector of the executed query.
	 *
	 * @param observed sorter invocations recorded during execution
	 * @param query query executed by the probe
	 * @return the captured ordering invocations, empty when the query skipped sorting
	 */
	@Nonnull
	private static List<OrderingInvocation> capturedRankingInvocations(
		@Nonnull List<SortInvocation> observed, @Nonnull Query query
	) {
		if (observed.isEmpty()) {
			return List.of();
		}
		final RankingCollector collector = observed.getFirst().context().queryContext().getRankingCollector();
		assertNotNull(collector, query::toString);
		for (final SortInvocation invocation : observed) {
			assertSame(collector, invocation.context().queryContext().getRankingCollector(), query::toString);
		}
		return collector.getInvocations();
	}

	/**
	 * Creates two scored segments with a source-free relevance ordering before them.
	 *
	 * @param requirements requested slice and extra results
	 * @return query over both scopes with two independently scored segments
	 */
	@Nonnull
	private static Query segmentPage(@Nonnull Require requirements) {
		final FilterConstraint text = textMatches("quartz ");
		return query(collection("Scopes"), filterBy(scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH)),
			orderBy(relevanceText(), segments(segment(entityHaving(text), orderBy(relevanceText()), limit(1)),
				segment(entityHaving(text), orderBy(relevanceText())))), requirements);
	}

	/**
	 * Plans and executes a request without ranking demand and checks that it left every ranking structure unused.
	 *
	 * @param context root planning context of a two-segment relevance request
	 * @param label request kind named by every failed assertion
	 */
	private static void assertRankingInactive(@Nonnull QueryPlanningContext context, @Nonnull String label) {
		final QueryPlan plan = QueryPlanner.planQuery(context);
		// the shared empty list is the contract: a plan without ranking publishes it instead of allocating a list
		assertSame(List.of(), plan.getOrderingOccurrences(), label);
		assertSame(List.of(), plan.getSegmentOccurrences(), label);
		assertSame(List.of(), plan.getSorterOrigins(), label);
		assertNull(readField(QueryPlanningContext.class, context, "orderingOccurrenceEnumeration"), label);
		int segments = 0;
		for (final Sorter sorter : plan.getSorters()) {
			if (sorter instanceof SegmentSorter segment) {
				segments++;
				assertSame(TextMatchesOccurrences.EMPTY, predicateOf(segment).getTextMatchesOccurrences(), label);
				final List<Sorter> embedded = readField(SegmentSorter.class, segment, "embeddedSorters");
				assertFalse(embedded.isEmpty(), label);
				for (final Sorter entry : embedded) {
					final RelevanceTextSorter relevance = assertInstanceOf(RelevanceTextSorter.class, entry, label);
					final int id = readField(RelevanceTextSorter.class, relevance, "orderingId");
					assertEquals(-1, id, label);
				}
			}
		}
		assertEquals(2, segments, label);
		final List<SortInvocation> observed = new ArrayList<>();
		probeRankingPlan(plan, observed);
		plan.execute();
		assertEquals(2, observed.size(), label);
		for (final SortInvocation invocation : observed) {
			assertNull(invocation.context().queryContext().getRankingCollector(), label);
		}
	}

	/**
	 * Observes the same sorter invocations used by the score explanation oracle.
	 *
	 * @param plan plan whose relevance sorters will be instrumented
	 * @param observed destination for actual sorter invocations in execution order
	 */
	private static void probeRankingPlan(@Nonnull QueryPlan plan, @Nonnull List<SortInvocation> observed) {
		writeField(QueryPlan.class, plan, "sorters", substitute(plan.getSorters(), observed, true));
	}

	/**
	 * Compares the live filter, page and scored candidate vectors on the same query with and without capture.
	 *
	 * @param evita engine holding the shared dataset
	 * @param session active query session
	 * @param query query executed in both demand modes
	 */
	private static void assertRankingDemandParity(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		assertDemandParity(evita, session, query, ACTIVE);
	}

	/** Compares membership, page results and the executed sorter inputs against a query without any demand. */
	private static void assertDemandParity(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nonnull TextMatchesOccurrenceDemand demand
	) {
		final QueryPlan ordinary = QueryPlanner.planQuery(rankingContext(evita, session, query, null));
		final QueryPlan ranked = QueryPlanner.planQuery(rankingContext(evita, session, query, demand));
		assertRankingDemandParity(ordinary, ranked);
	}

	/**
	 * Executes and compares the filter, page and scored candidate vectors of two planned queries.
	 *
	 * @param ordinary plan without ranking capture
	 * @param ranked plan with ranking capture
	 * @return the observed sorter invocations in the ranked plan
	 */
	@Nonnull
	private static List<SortInvocation> assertRankingDemandParity(
		@Nonnull QueryPlan ordinary, @Nonnull QueryPlan ranked
	) {
		final Query query = ranked.getSourceQuery();
		final List<SortInvocation> ordinarySorts = new ArrayList<>();
		final List<SortInvocation> rankedSorts = new ArrayList<>();
		probeRankingPlan(ordinary, ordinarySorts);
		probeRankingPlan(ranked, rankedSorts);
		final EvitaResponse<EntityReference> expected = ordinary.execute();
		final EvitaResponse<EntityReference> actual = ranked.execute();
		assertArrayEquals(
			ordinary.getFilter().compute().getArray(), ranked.getFilter().compute().getArray(), query::toString
		);
		assertEquals(expected.getTotalRecordCount(), actual.getTotalRecordCount(), query::toString);
		assertEquals(expected.getRecordData(), actual.getRecordData(), query::toString);
		assertEquals(ordinarySorts.size(), rankedSorts.size(), query::toString);
		for (int i = 0; i < ordinarySorts.size(); i++) {
			final SortInvocation before = ordinarySorts.get(i);
			final SortInvocation after = rankedSorts.get(i);
			assertArrayEquals(before.input(), after.input());
			assertArrayEquals(before.written(), after.written());
			assertArrayEquals(scoreProbe(before), scoreProbe(after));
		}
		return rankedSorts;
	}

	/**
	 * Scores the exact candidates through the executed relevance sorter's inputs.
	 *
	 * @param invocation executed sorter and its scoped input
	 * @return composites aligned with that input
	 */
	@Nonnull
	private static long[] scoreProbe(@Nonnull SortInvocation invocation) {
		final RelevanceTextSorter sorter = invocation.probe();
		return FulltextScoreCombiner.combine(
			invocation.input(), readField(RelevanceTextSorter.class, sorter, "accessors"),
			readField(RelevanceTextSorter.class, sorter, "scoringPolicy"),
			readField(RelevanceTextSorter.class, sorter, "weights")
		).composites();
	}

	/**
	 * Compares the capture with fresh scoring on the probe's input and scores explained for the selected keys.
	 *
	 * @param plan plan supplying the scoring configuration used by the sorter
	 * @param response result page written by the executed plan
	 * @param observed actual sorter input and written slice
	 * @param invocation captured selection to check against the scorer and explanation
	 */
	private static void assertCapturedPrefix(
		@Nonnull QueryPlan plan, @Nonnull EvitaResponse<EntityReference> response,
		@Nonnull SortInvocation observed, @Nonnull OrderingInvocation invocation
	) {
		final OrderingOccurrence ordering = plan.getOrderingOccurrences().get(invocation.ordering());
		assertSame(ordering.accessors(), readField(RelevanceTextSorter.class, observed.probe(), "accessors"));
		assertSame(ordering.policy(), readField(RelevanceTextSorter.class, observed.probe(), "scoringPolicy"));
		assertEquals(ordering.weights(), readField(RelevanceTextSorter.class, observed.probe(), "weights"));
		final Result combined = FulltextScoreCombiner.combine(
			observed.input(), ordering.accessors(), ordering.policy(), ordering.weights()
		);
		final Result expected = FulltextPhaseOneScorer.selectTopN(
			observed.input(), combined.composites(), observed.end(), combined.postingsWalked()
		);
		assertEquals(RANKED, invocation.status());
		assertEquals(observed.context().peak(), invocation.incomingPeak());
		assertEquals(observed.context().skipped(), invocation.incomingSkipped());
		assertEquals(observed.input().length, invocation.rankable());
		assertEquals(expected.matchedDocuments(), invocation.matched());
		assertArrayEquals(expected.primaryKeys(), invocation.keys());
		assertArrayEquals(expected.composites(), invocation.composites());
		assertEquals(Math.min(observed.start(), expected.primaryKeys().length), invocation.localSkipped());
		assertEquals(observed.written().length, invocation.written());
		assertArrayEquals(observed.written(),
			Arrays.copyOfRange(invocation.keys(), invocation.localSkipped(), invocation.keys().length));
		assertArrayEquals(observed.written(), response.getRecordData().stream().skip(invocation.incomingPeak())
			.limit(invocation.written()).mapToInt(EntityReference::getPrimaryKey).toArray());

		final int[] sorted = Arrays.stream(invocation.keys()).sorted().toArray();
		final CombinedScores explanation = FulltextScoreCombiner.explain(
			sorted, ordering.accessors(), ordering.policy(), ordering.weights()
		);
		for (int i = 0; i < invocation.keys().length; i++) {
			assertEquals(invocation.composites()[i],
				explanation.composites()[Arrays.binarySearch(sorted, invocation.keys()[i])]);
		}
	}

	/**
	 * Checks the documented one-based local ranks and global positions of the written keys.
	 *
	 * @param invocation captured counters and number of written keys
	 * @param ranks expected local ranks of the written keys
	 * @param positions expected global positions of the written keys
	 */
	private static void assertLocalRanks(
		@Nonnull OrderingInvocation invocation, @Nonnull int[] ranks, @Nonnull int[] positions
	) {
		assertArrayEquals(ranks, IntStream.range(0, invocation.written())
			.map(i -> invocation.localSkipped() + i + 1).toArray());
		assertArrayEquals(positions, IntStream.range(0, invocation.written())
			.map(i -> invocation.incomingSkipped() + invocation.incomingPeak() + invocation.localSkipped() + i + 1)
			.toArray());
	}

	/**
	 * Instruments the plan's relevance sorters, keeping their invocations including those that rank nothing.
	 *
	 * @param plan plan whose relevance sorters will be instrumented
	 * @return destination receiving the invocations once the plan executes
	 */
	@Nonnull
	private static List<SortInvocation> observeRanking(@Nonnull QueryPlan plan) {
		final List<SortInvocation> observed = new ArrayList<>();
		probeRankingPlan(plan, observed);
		return observed;
	}

	/**
	 * Hands the plan's first, already instrumented relevance sorter an empty input while its window is open. A
	 * top-level chain stops at a full page before its keys run out, so only this reaches the sorter's own empty-input
	 * exit with the real planned sorter and the live execution context.
	 *
	 * @param plan instrumented plan whose chain is replaced by the empty-input call
	 */
	private static void feedEmptyInput(@Nonnull QueryPlan plan) {
		final Sorter relevance = plan.getSorters().iterator().next();
		final Sorter emptyInput = (context, result, skipped) -> {
			relevance.sortAndSlice(new SortingContext(context.queryContext(), EmptyBitmap.INSTANCE,
				context.startIndex(), context.endIndex(), context.peak(), context.skipped()), result, skipped);
			return context;
		};
		writeField(QueryPlan.class, plan, "sorters", List.of(emptyInput));
	}

	/**
	 * Executes an instrumented plan and verifies that its only invocation ranked nothing and retained no slice.
	 *
	 * @param plan plan containing the ordering to exercise
	 * @param observed invocations the instrumented relevance sorters record
	 * @param status expected reason no ranked prefix was produced
	 */
	private static void verifyRecordedStatus(
		@Nonnull QueryPlan plan, @Nonnull List<SortInvocation> observed, @Nonnull OrderingStatus status
	) {
		final String label = "status " + status;
		plan.execute();
		assertEquals(1, observed.size(), label);
		final RankingCollector collector = observed.getFirst().context().queryContext().getRankingCollector();
		assertEquals(status, collector.getStatus(0), label);
		final OrderingInvocation invocation = collector.getInvocations().getFirst();
		assertEquals(status, invocation.status(), label);
		assertEquals(observed.getFirst().context().peak(), invocation.incomingPeak(), label);
		assertEquals(observed.getFirst().context().skipped(), invocation.incomingSkipped(), label);
		assertEquals(0, invocation.rankable(), label);
		assertEquals(0, invocation.matched(), label);
		assertEquals(0, invocation.keys().length, label);
		assertEquals(0, invocation.composites().length, label);
		assertEquals(0, invocation.localSkipped(), label);
		assertEquals(0, invocation.written(), label);
	}

	/**
	 * Asserts the positional identity of one planned ordering.
	 *
	 * @param orderings planned relevance orderings in query order
	 * @param id expected ordering id
	 * @param segment expected enclosing segment ordinal, null for a top-level ordering
	 * @param positions expected child slots from the ordering root
	 */
	private static void assertOrderingPosition(
		@Nonnull List<OrderingOccurrence> orderings, int id, @Nullable Integer segment, @Nonnull int... positions
	) {
		final OrderingOccurrence ordering = orderings.get(id);
		assertEquals(id, ordering.id());
		assertEquals(segment, ordering.segment());
		assertArrayEquals(positions, ordering.positions());
	}

	/**
	 * Finds the occurrence ids of a formula-tree slot by the original text constraint.
	 *
	 * @param ordering relevance ordering whose slots are searched
	 * @param origin text constraint owning the requested score slot
	 * @return occurrence ids attributed to that slot
	 */
	@Nonnull
	private static int[] scoreSlots(@Nonnull OrderingOccurrence ordering, @Nonnull TextMatches origin) {
		for (int i = 0; i < ordering.slotKeys().length; i++) {
			if (ordering.slotKeys()[i] instanceof SourceIdentity key && origin.equals(key.origin())) {
				return ordering.slotOccurrenceIds()[i];
			}
		}
		throw new AssertionError("Missing score slot for " + origin + " in " + Arrays.toString(ordering.slotKeys()));
	}

	/**
	 * Verifies ids of each independent reference key, including the empty mask of a negated search.
	 *
	 * @param ordering relevance ordering holding the reference slots
	 * @param text positive direct reference constraint
	 * @param negated direct reference constraint under odd negation
	 * @param segment whether to expect the segment predicate ids alongside the main-filter ids
	 */
	private static void assertReferenceSlots(
		@Nonnull OrderingOccurrence ordering, @Nonnull TextMatches text, @Nonnull TextMatches negated, boolean segment
	) {
		assertEquals(4, ordering.slotKeys().length);
		for (int i = 0; i < ordering.slotKeys().length; i++) {
			final ReferencedFulltextPlace place = assertInstanceOf(
				ReferencedFulltextPlace.class, ordering.slotKeys()[i]
			);
			final int[] ids = ordering.slotOccurrenceIds()[i];
			if (place.textKind() == ReferenceTextPlaceKind.DIRECT_REFERENCE_TEXT && negated.equals(place.origin())) {
				assertEquals(0, ids.length);
			} else {
				final int id;
				if (place.textKind() == ReferenceTextPlaceKind.DIRECT_REFERENCE_TEXT) {
					assertEquals(text, place.origin());
					id = 0;
				} else {
					id = "r".equals(place.referenceName()) ? 1 : 2;
				}
				assertArrayEquals(segment ? new int[]{id, id + 4} : new int[]{id}, ids);
			}
		}
	}

	/**
	 * Reads the actual memo value retained by the segment sorter.
	 *
	 * @param segment planned sorter that kept the predicate
	 * @return scored predicate formula held by the segment sorter
	 */
	@Nonnull
	private static ScoredFilterFormula predicateOf(@Nonnull SegmentSorter segment) {
		return assertInstanceOf(ScoredFilterFormula.class, readField(SegmentSorter.class, segment, "filter"));
	}

	/**
	 * Reads the segment predicate memo values after ordinary or verification planning.
	 *
	 * @param context root planning context owning the memo
	 * @return the scored predicates that were planned for this query
	 */
	@Nonnull
	private static List<ScoredFilterFormula> scoredPredicatesInMemo(@Nonnull QueryPlanningContext context) {
		final Map<?, ?> memo = readField(QueryPlanningContext.class, context, "internalCache");
		return memo.values().stream()
			.filter(ScoredFilterFormula.class::isInstance).map(ScoredFilterFormula.class::cast).toList();
	}

	/**
	 * Plans with the explicit ranking demand through the root planner.
	 *
	 * @param evita engine holding the shared dataset
	 * @param session active query session
	 * @param query query whose ranking metadata is requested
	 * @return planned query with ranking demand enabled
	 */
	@Nonnull
	private static QueryPlan rankingPlan(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		return QueryPlanner.planQuery(rankingContext(evita, session, query, ACTIVE));
	}

	/**
	 * Creates the same root context and telemetry node as production.
	 *
	 * @param evita engine holding the shared dataset
	 * @param session active query session
	 * @param query query to plan
	 * @param demand explicit occurrence demand or null to resolve it from the request
	 * @return root planning context for the supplied query and demand
	 */
	@Nonnull
	private static QueryPlanningContext rankingContext(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nullable TextMatchesOccurrenceDemand demand
	) {
		final EvitaRequest request = new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null);
		return rankingContext(evita, session, query, demand,
			request.isQueryTelemetryRequested() ? QueryTelemetry.root(QueryPhase.OVERALL) : null);
	}

	/**
	 * Creates a root context that reports its planning steps to a telemetry node the caller holds.
	 *
	 * @param evita engine holding the shared dataset
	 * @param session active query session
	 * @param query query to plan
	 * @param demand explicit occurrence demand or null to resolve it from the request
	 * @param telemetry root telemetry node, or null to collect none
	 * @return root planning context for the supplied query and demand
	 */
	@Nonnull
	private static QueryPlanningContext rankingContext(
		@Nonnull Evita evita, @Nonnull EvitaSessionContract session, @Nonnull Query query,
		@Nullable TextMatchesOccurrenceDemand demand, @Nullable QueryTelemetry telemetry
	) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final EntityCollection collection = (EntityCollection) catalog
			.getCollectionForEntityOrThrowException(query.getCollection().getEntityType());
		final Map<EntityIndexKey, EntityIndex> indexes = readField(EntityCollection.class, collection, "indexes");
		final Map<Integer, EntityIndex> byPk = readField(EntityCollection.class, collection, "indexesByPrimaryKey");
		final EvitaSessionContract actual = Proxy.isProxyClass(session.getClass()) ?
			readField(Proxy.getInvocationHandler(session).getClass(), Proxy.getInvocationHandler(session),
				"evitaSession") : session;
		final EvitaRequest request = new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null);
		return demand == null ?
			new QueryPlanningContext(catalog, collection, actual, request, telemetry, indexes, byPk,
				NoCacheSupervisor.INSTANCE) :
			new QueryPlanningContext(catalog, collection, actual, request, telemetry, indexes, byPk,
				NoCacheSupervisor.INSTANCE, demand);
	}

	/**
	 * Lists the operation path of every step below a telemetry node in visiting order.
	 *
	 * @param telemetry root node of a planned query
	 * @return slash-separated phase names from the root to each step
	 */
	@Nonnull
	private static List<String> stepPaths(@Nonnull QueryTelemetry telemetry) {
		final List<String> paths = new ArrayList<>();
		collectStepPaths(telemetry, "", paths);
		return paths;
	}

	/**
	 * Appends the path of a step and of all its descendants.
	 *
	 * @param step telemetry step being visited
	 * @param parentPath path of the enclosing step
	 * @param destination paths collected so far
	 */
	private static void collectStepPaths(
		@Nonnull QueryTelemetry step, @Nonnull String parentPath, @Nonnull List<String> destination
	) {
		final String path = parentPath + "/" + step.getOperation();
		destination.add(path);
		for (final QueryTelemetry child : step.getSteps()) {
			collectStepPaths(child, path, destination);
		}
	}
}
