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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.metric.event.query.FinishedEvent;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that a query answered by the empty plan reports sane planning and execution durations.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Empty query plan observability")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(OBSERVABILITY)
class QueryPlanBuilderEmptyPlanTest implements EvitaTestSupport {
	private static final String CATALOG = "catalog";
	private static final String PRODUCT = "product";

	/**
	 * Verifies that the empty plan marks the end of planning, so that the execution duration of the finished event is
	 * not measured from the epoch.
	 */
	@Test
	@DisplayName("Empty plan starts the execution of the finished event")
	void shouldStartExecutingWhenEmptyPlanIsBuilt() {
		final TestPaths paths = createTestPaths("QueryPlanBuilderEmptyPlanTest");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(CATALOG);
			evita.updateCatalog(CATALOG, session -> {
				session.defineEntitySchema(PRODUCT).updateVia(session);
				session.upsertEntity(session.createNewEntity(PRODUCT, 1));
			});
			try (final EvitaSessionContract session = evita.createReadOnlySession(CATALOG)) {
				final EntityCollection collection = ((Catalog) evita.getCatalogInstanceOrThrowException(CATALOG))
					.getCollectionForEntityInternal(PRODUCT)
					.orElseThrow();
				final Query query = Query.query(collection(PRODUCT), filterBy(entityPrimaryKeyInSet(1)));
				final Function<EvitaSessionContract, QueryPlanningContext> contextFactory =
					internal -> collection.createQueryContext(
						new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null), internal
					);
				final QueryPlanningContext context = ((EvitaInternalSessionContract) session).execute(contextFactory);
				final FinishedEvent event = context.getQueryFinishedEvent();
				assertNotNull(event);
				assertEquals(0L, event.getPlanned(), "The event must not be started before a plan is built");

				final QueryPlan plan = QueryPlanBuilder.empty(context);
				assertTrue(event.getPlanned() > 0L, "Building the empty plan must start the event");

				plan.execute();
				assertTrue(
					event.getExecutionDurationMilliseconds() < TimeUnit.MINUTES.toMillis(1),
					"Execution duration must be measured from the plan, not from the epoch, but was "
						+ event.getExecutionDurationMilliseconds() + " ms"
				);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}
}
