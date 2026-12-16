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

package io.evitadb.core.query;

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.HistogramBehavior;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.cache.FormulaCacheSupervisor.Statistics;
import io.evitadb.core.cache.FormulaCacheTestSessions;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.query.algebra.base.AndFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.extraResult.EvitaResponseExtraResultComputer;
import io.evitadb.core.query.extraResult.translator.histogram.cache.CacheableHistogramContract;
import io.evitadb.core.query.extraResult.translator.histogram.producer.PriceHistogramComputer;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.dataType.Scope;
import io.evitadb.index.bitmap.BaseBitmap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.CACHE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/**
 * Observes the production cache during a discarded empty plan and a reference check inside a plan over data.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Constraint checking leaves formula cache statistics untouched")
@Tag(ENGINE)
@Tag(CACHE)
@Tag(QUERY)
class FormulaCacheConstraintCheckTest extends FormulaCacheScenarioSupport {

	/**
	 * Uses the same query on two catalogs. In the populated catalog the archive has owners but no type index
	 * for the reference, so planning checks the archived branch before translating the live branch over data.
	 */
	@Test
	@DisplayName("Empty and partial checks bypass the cache while the populated query uses it")
	void shouldBypassCacheDuringEmptyAndPartialConstraintChecks() {
		start(0);
		populateCatalog("empty", false);
		populateCatalog("populated", true);
		final FilterConstraint reference = referenceHaving(
			"brand", entityHaving(scope(Scope.LIVE), attributeEquals("code", "match"))
		);
		final Query query = Query.query(
			collection("product"),
			filterBy(
				scope(Scope.ARCHIVED, Scope.LIVE),
				referenceHaving("brand", entityPrimaryKeyInSet(1)),
				inScope(Scope.ARCHIVED, reference),
				inScope(Scope.LIVE, reference),
				attributeBetween("amount", 1, 10)
			),
			require(
				attributeHistogram(4, "amount"),
				debug(DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS, DebugMode.PREFER_PREFETCHING)
			)
		);

		final Statistics beforeEmpty = cacheStatistics();
		assertEquals(0, executeObservingChecks("empty", query));
		assertEquals(beforeEmpty, cacheStatistics(), "The empty query changed formula cache statistics");

		final Statistics beforeData = cacheStatistics();
		assertEquals(2, executeObservingChecks("populated", query));
		final Statistics afterData = cacheStatistics();
		assertTrue(afterData.misses() > beforeData.misses(), "The populated query must look up cache entries");
		assertTrue(afterData.admissions() > beforeData.admissions(), "The populated query must admit cache entries");
		assertEquals(2, executeObservingChecks("populated", query));
		assertTrue(cacheStatistics().hits() > afterData.hits(), "The repeated populated query must hit the cache");
	}

	/**
	 * Observes each real check and exercises objects bound before the check from inside that same scope.
	 * The probes use detached inputs, so they add no index or entity reads to the translation.
	 *
	 * @param catalogName catalog supplying the empty or populated index selection
	 * @param query identical query for both catalogs
	 * @return the number of admitted products
	 */
	private int executeObservingChecks(@Nonnull String catalogName, @Nonnull Query query) {
		final Catalog catalog = (Catalog) this.enabled.getCatalogInstanceOrThrowException(catalogName);
		try (final EvitaSession session = FormulaCacheTestSessions.readOnly(this.enabled, catalogName)) {
			final QueryPlanningContext context = spy(
				catalog.getCollectionForEntityInternal("product").orElseThrow().createQueryContext(
					new EvitaRequest(query.normalizeQuery(), MOMENT, EntityReference.class, null), session
				)
			);
			assertTrue(context.isFormulaCacheEnabled(), "The context must pass the cache's root gate");
			final AtomicInteger checks = new AtomicInteger();
			try (final QueryExecutionContext execution = context.createExecutionContext()) {
				assertTrue(execution.isFormulaCacheUsable());
				final AndFormula bound = new AndFormula(new BaseBitmap(1, 2), new BaseBitmap(2, 3));
				context.analyse(bound);
				bound.initialize(execution);
				final PriceHistogramComputer computer = new PriceHistogramComputer(
					2, HistogramBehavior.STANDARD, 0, QueryPriceMode.WITH_TAX,
					EmptyFormula.INSTANCE, EmptyFormula.INSTANCE
				);
				computer.initialize(execution);
				final EvitaResponseExtraResultComputer<CacheableHistogramContract> wrapped =
					execution.analyse(computer);
				assertNotSame(computer, wrapped, "The histogram probe must be eligible outside the check");

				final AtomicBoolean observing = new AtomicBoolean();
				doAnswer(call -> {
					if (observing.get()) {
						return call.callRealMethod();
					}
					final Runnable translate = call.getArgument(0);
					final Statistics before = cacheStatistics();
					observing.set(true);
					try {
						context.runInConstraintCheckMode(() -> {
							translate.run();
							assertSame(computer, execution.analyse(computer), "Check must bypass histogram analysis");
							bound.compute();
							wrapped.compute();
							assertEquals(before, cacheStatistics(), "The constraint check touched the formula cache");
							context.resolveDataForConstraintRefusal(() -> {
								wrapped.compute();
								assertEquals(before, cacheStatistics(), "Refusal resolution touched the formula cache");
								return null;
							});
							checks.incrementAndGet();
						});
					} finally {
						observing.set(false);
					}
					return null;
				}).when(context).runInConstraintCheckMode(any(Runnable.class));
				final EvitaResponse<EntityReference> response = QueryPlanner.planQuery(context).execute();
				assertTrue(checks.get() > 0, "The query must reach constraint check mode");
				if (response.getTotalRecordCount() == 0) {
					verify(context, never()).createVerificationSibling(any());
				}
				return response.getTotalRecordCount();
			}
		}
	}

	/**
	 * Creates identical schemas and inserts two linked live products plus an unlinked archived product when populated.
	 *
	 * @param name catalog name
	 * @param withProducts whether to add the product rows
	 */
	private void populateCatalog(@Nonnull String name, boolean withProducts) {
		this.enabled.defineCatalog(name).updateViaNewSession(this.enabled);
		this.enabled.updateCatalog(name, session -> {
			session.defineEntitySchema("brand").withoutGeneratedPrimaryKey()
				.withAttribute("code", String.class, attr -> attr.filterable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("brand", 1).setAttribute("code", "match"));
			session.defineEntitySchema("product").withoutGeneratedPrimaryKey()
				.withAttribute("amount", Integer.class, attr -> attr.filterableInScope(Scope.values()))
				.withReferenceToEntity("brand", "brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioningInScope(Scope.values()))
				.updateVia(session);
			if (withProducts) {
				session.upsertEntity(session.createNewEntity("product", 1).setAttribute("amount", 2)
					.setReference("brand", 1));
				session.upsertEntity(session.createNewEntity("product", 2).setAttribute("amount", 4)
					.setReference("brand", 1));
				session.upsertEntity(session.createNewEntity("product", 3).setAttribute("amount", 6));
				session.archiveEntity("product", 3);
			}
			session.goLiveAndClose();
		});
	}
}
