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

package io.evitadb.externalApi.grpc;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.AttributePosition;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingEntity;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.RankingSegment;
import io.evitadb.core.Evita;
import io.evitadb.driver.EvitaClient;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase.EXECUTION_SORT_AND_SLICE;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.RANKED;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises ranking telemetry through the Java client's real gRPC connection. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("gRPC ranking telemetry")
class GrpcRankingTelemetryFunctionalTest {
	private static final String DATA_SET = "GrpcRankingTelemetry";
	private static final String CATALOG = "rankingTelemetry";
	private static final String ENTITY = "rankedPage";
	private static final long FIRST_CODE = 3_000_000_000L;

	/** Walks the telemetry tree to locate the step that recorded ranking. */
	@Nonnull
	private static Stream<QueryTelemetry> steps(@Nonnull QueryTelemetry telemetry) {
		return Stream.concat(
			Stream.of(telemetry), telemetry.getSteps().stream().flatMap(GrpcRankingTelemetryFunctionalTest::steps)
		);
	}

	/** Reads telemetry through either the local engine or the client. */
	@Nonnull
	private static QueryTelemetry readTelemetry(@Nonnull EvitaSessionContract session, @Nonnull Query query) {
		final QueryTelemetry telemetry =
			session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		return telemetry;
	}

	/** Finds the unique ranking record and checks that it is attached to the executed sort. */
	@Nonnull
	private static RankingExplanation ranking(@Nonnull QueryTelemetry telemetry) {
		final List<QueryTelemetry> rankingSteps = steps(telemetry).filter(step -> step.getRanking() != null).toList();
		assertEquals(1, rankingSteps.size());
		final QueryTelemetry step = rankingSteps.getFirst();
		assertEquals(EXECUTION_SORT_AND_SLICE, step.getOperation());
		return step.getRanking();
	}

	/** Creates text hits with different term counts and a separate sortable attribute. */
	@DataSet(value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE})
	void createRankingDataSet(@Nonnull Evita evita) {
		evita.defineCatalog(CATALOG);
		evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(ENTITY).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("title", String.class, attribute -> attribute.localized().searchable())
				.withAttribute("code", Long.class, attribute -> attribute.sortable())
				.updateVia(session);
			for (int key = 1; key <= 5; key++) {
				session.upsertEntity(session.createNewEntity(ENTITY, key)
					.setAttribute("title", Locale.ENGLISH, ("quartz ".repeat(5 - key) + "plain ".repeat(key)).trim())
					.setAttribute("code", FIRST_CODE + key));
			}
			session.goLiveAndClose();
		});
	}

	/** Compares segmented ranking with and without the matching record requested alongside it. */
	@ParameterizedTest(name = "textMatching requested = {0}")
	@ValueSource(booleans = {false, true})
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded ranking record through the Java client")
	void shouldMatchEmbeddedRanking(boolean withMatching, @Nonnull Evita evita, @Nonnull EvitaClient client) {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH),
				or(textMatches("quartz "), entityPrimaryKeyInSet(1, 2, 3, 4, 5))),
			orderBy(segments(
				segment(orderBy(relevanceText(attributeWeight("title", new BigDecimal("100000000")))), limit(1)),
				segment(orderBy(attributeNatural("code", DESC))),
				segment(orderBy(attributeNatural("code", ASC)))
			)),
			require(
				page(1, 3),
				withMatching ? queryTelemetry(textRanking(), textMatching()) : queryTelemetry(textRanking())
			)
		);
		final QueryTelemetry embedded = evita.queryCatalog(CATALOG, session -> {
			return readTelemetry(session, query);
		});
		final QueryTelemetry remote = client.queryCatalog(CATALOG, session -> {
			return readTelemetry(session, query);
		});
		final RankingExplanation ranking = ranking(remote);
		assertEquals(ranking(embedded), ranking);
		assertEquals(embedded.getTextMatching(), remote.getTextMatching());
		if (withMatching) {
			assertNotNull(remote.getTextMatching());
			assertFalse(remote.getTextMatching().searches().isEmpty());
		} else {
			assertNull(remote.getTextMatching());
		}

		assertEquals(List.of(1, 5, 4), ranking.entities().stream().map(RankingEntity::primaryKey).toList());
		assertEquals(RANKED, ranking.orderings().getFirst().status());
		assertEquals(new BigDecimal("1.0E+8"), ranking.orderings().getFirst().steps().getFirst()
			.policy().places().getFirst().weight());
		final RankingEntity first = ranking.entities().getFirst();
		assertNotNull(first.text());
		assertEquals(1, first.text().rank());
		assertTrue(first.text().strength().total().signum() > 0);
		assertNull(first.attribute());

		final RankingEntity byAttribute = ranking.entities().get(1);
		assertEquals(1, byAttribute.segment());
		assertEquals(new AttributePosition("code", 1, FIRST_CODE + 5), byAttribute.attribute());
		assertNull(byAttribute.ordering());
		assertNull(byAttribute.text());

		assertEquals(3, ranking.segments().size());
		final RankingSegment last = ranking.segments().getLast();
		assertFalse(last.reached());
		assertNull(last.firstPosition());
		assertNull(last.entitiesTaken());
		assertNull(last.complete());
	}
}
