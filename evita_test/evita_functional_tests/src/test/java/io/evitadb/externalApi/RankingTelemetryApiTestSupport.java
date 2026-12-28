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

package io.evitadb.externalApi;

import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.core.Evita;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Shared catalog and record lookup for comparing ranking telemetry across API transports. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class RankingTelemetryApiTestSupport {
	/** Collection of the ranked entities. */
	public static final String ENTITY = "rankedPage";

	/**
	 * Creates text hits with different term counts and two sortable attributes with precision-sensitive values:
	 * codes above 2^53 and dates at the end of the four-digit year range.
	 *
	 * @param evita   embedded engine serving the catalog to the APIs
	 * @param catalog name of the catalog, distinct for each data set
	 */
	public static void createRankingCatalog(@Nonnull Evita evita, @Nonnull String catalog) {
		evita.defineCatalog(catalog);
		evita.updateCatalog(catalog, session -> {
			session.defineEntitySchema(ENTITY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, attribute -> attribute.localized().searchable())
				.withAttribute("code", Long.class, attribute -> attribute.sortable())
				.withAttribute("releaseDate", LocalDate.class, attribute -> attribute.sortable())
				.updateVia(session);
			for (int key = 1; key <= 5; key++) {
				session.upsertEntity(session.createNewEntity(ENTITY, key)
					.setAttribute("title", Locale.ENGLISH, ("quartz ".repeat(5 - key) + "plain ".repeat(key)).trim())
					.setAttribute("code", 9_007_199_254_740_992L + key)
					.setAttribute("releaseDate", LocalDate.of(9999, 12, 27).plusDays(key)));
			}
			session.goLiveAndClose();
		});
	}

	/**
	 * Finds the ranking record and requires it on exactly one step, the executed sort.
	 *
	 * @param telemetry root of the telemetry tree
	 * @return the only ranking record in the tree
	 */
	@Nonnull
	public static RankingExplanation findRanking(@Nonnull QueryTelemetry telemetry) {
		final List<QueryTelemetry> rankingSteps = steps(telemetry).filter(step -> step.getRanking() != null).toList();
		assertEquals(1, rankingSteps.size());
		final QueryTelemetry step = rankingSteps.getFirst();
		assertEquals(EXECUTION_SORT_AND_SLICE, step.getOperation());
		return step.getRanking();
	}

	/**
	 * Visits each node of the telemetry tree, parents before their children.
	 *
	 * @param telemetry root of the visited subtree
	 * @return the root followed by all its descendants
	 */
	@Nonnull
	private static Stream<QueryTelemetry> steps(@Nonnull QueryTelemetry telemetry) {
		return Stream.concat(
			Stream.of(telemetry), telemetry.getSteps().stream().flatMap(RankingTelemetryApiTestSupport::steps)
		);
	}
}
