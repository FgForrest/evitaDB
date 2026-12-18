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
import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermFate;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.core.Evita;
import io.evitadb.driver.EvitaClient;
import io.evitadb.externalApi.EntityTelemetryApiTestSupport;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState.*;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.MAX_TERMS_PER_PLACE;
import static io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus.*;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.CATEGORY_REFERENCE;
import static io.evitadb.externalApi.EntityTelemetryApiTestSupport.ENTITY;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises entity telemetry through the Java client's real gRPC connection. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("gRPC entity telemetry")
class GrpcEntityTelemetryFunctionalTest {
	private static final String DATA_SET = "GrpcEntityTelemetry";
	private static final String CATALOG = "entityTelemetry";

	/** Creates the common catalog over the gRPC-enabled test server. */
	@DataSet(value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE})
	void createEntityDataSet(@Nonnull Evita evita) {
		EntityTelemetryApiTestSupport.createEntityCatalog(evita, CATALOG);
	}

	/** Compares six query outcomes and the evidence attached to the skipped and lower-ranked keys. */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded entity states and off-page ordering evidence")
	void shouldMatchEmbeddedStatesAndOrderings(@Nonnull Evita evita, @Nonnull EvitaClient client) {
		final Query query = query(
			collection(ENTITY),
			filterBy(scope(LIVE), entityLocaleEquals(Locale.ENGLISH), textMatches("quartz ", inAttribute("title"))),
			orderBy(segments(segment(orderBy(relevanceText()), limit(1)), segment(orderBy(relevanceText())))),
			require(strip(1, 1), queryTelemetry(explainMissingPrimaryKeys(99, 6, 5, 4, 3, 2, 1)))
		);
		final List<ExplainedEntity> entities = compare(evita, client, query).entities();
		assertEquals(List.of(1, 2, 3, 4, 5, 6, 99), entities.stream().map(ExplainedEntity::primaryKey).toList());
		assertEquals(
			List.of(IN_RESULT_OFF_PAGE, ON_PAGE, IN_RESULT_OFF_PAGE, EXCLUDED_BY_FILTER, NO_VALUES_IN_LOCALE,
				NOT_IN_SCOPE, PRIMARY_KEY_ABSENT),
			entities.stream().map(ExplainedEntity::state).toList()
		);
		assertEquals(2, entities.get(1).position());
		assertEquals(ARCHIVED, entities.get(5).scope());
		assertNull(entities.getLast().scope());
		final ExcludingConstraint exclusion = entities.get(3).excludedBy().getFirst();
		assertEquals("filterBy › textMatches", exclusion.path());
		assertEquals("textMatches('quartz ',inAttribute('title'))", exclusion.constraint());

		final ExplainedEntity skipped = entities.getFirst();
		assertEquals(0, skipped.takenBy());
		final OrderingRank beforePage = skipped.orderings().getFirst();
		assertEquals(1, beforePage.rank());
		assertEquals(1, beforePage.position());
		assertNotNull(beforePage.score());
		assertEquals(0, skipped.orderings().getLast().takenBy());

		final ExplainedEntity belowPage = entities.get(2);
		assertEquals(new NotTakenBy(0, NotTakenReason.LIMIT, true), belowPage.notTakenBy().getFirst());
		final OrderingRank beyondWindow = belowPage.orderings().getLast();
		assertEquals(2, beyondWindow.rank());
		assertNotNull(beyondWindow.score());
		final LastOnPage boundary = beyondWindow.lastOnPage();
		assertNotNull(boundary);
		assertEquals(2, boundary.primaryKey());
		assertEquals(1, boundary.rank());
		assertEquals(2, boundary.position());
		assertNotNull(boundary.score());
	}

	/** Checks matched, missing and empty searches plus the evidence caps and stale analyzer generation. */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded text sources, stored terms and outdated field")
	void shouldMatchEmbeddedTextSources(@Nonnull Evita evita, @Nonnull EvitaClient client) {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), or(
				textMatches("amber ", inAttribute("title")),
				textMatches("amber zircon ", inAttribute("title"),
					inReference(CATEGORY_REFERENCE, inEntity(inAttribute("name")))),
				textMatches("antique ", inAttribute("legacy"))
			)),
			require(queryTelemetry(explainMissingPrimaryKeys(4, 7), textMatching()))
		);
		final List<TextSource> sources = compare(evita, client, query).entities().getFirst().textSources();
		assertEquals(List.of(MATCHED, WORDS_MISSING, MATCHES_NOTHING),
			sources.stream().map(TextSource::status).toList());
		assertEquals(FulltextTermExactness.EXACT, sources.getFirst().words().getFirst().matchedAs());
		final SourceWord missing = sources.get(1).words().getLast();
		assertEquals("zircon", missing.text());
		assertNull(missing.matchedAs());
		assertTrue(missing.storedText().stream().anyMatch(place -> place.target() == null));
		final PlaceText composed = missing.storedText().stream()
			.filter(place -> Integer.valueOf(1).equals(place.target())).findFirst().orElseThrow();
		assertEquals(CATEGORY_REFERENCE, composed.place().composedThrough());
		assertEquals(MAX_TERMS_PER_PLACE, composed.terms().size());
		assertEquals(3, composed.omittedTerms());
		assertEquals(List.of(new OmittedTargets(CATEGORY_REFERENCE, 2)), missing.omittedTargets());
		final TextSource empty = sources.getLast();
		assertEquals(EmptyReason.NO_CURRENT_PLACE, empty.emptyReason());
		assertEquals(List.of(new TextPlace(FulltextFieldKind.ATTRIBUTE, null, "legacy", null)), empty.outdatedPlaces());
	}

	/** Exercises an unfinished word retained via composition after the own-field fuzzy expansion was withdrawn. */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded cut expansion for a missing word")
	void shouldMatchEmbeddedCutTerms(@Nonnull Evita evita, @Nonnull EvitaClient client) {
		final Query query = query(
			collection(ENTITY),
			filterBy(entityLocaleEquals(Locale.ENGLISH), textMatches("pasto", inAttribute("cutText"),
				inReference(CATEGORY_REFERENCE, inEntity(inAttribute("name"))))),
			require(queryTelemetry(explainMissingPrimaryKeys(4, 7)))
		);
		final List<ExplainedEntity> entities = compare(evita, client, query).entities();
		assertEquals(ON_PAGE, entities.getLast().state());
		final TextSource source = entities.getFirst().textSources().getFirst();
		assertEquals(WORDS_MISSING, source.status());
		assertEquals(List.of(new CutTerm(0, "pasta", FulltextTermExactness.FUZZY, 1, TermFate.COMPLETION_WITHDRAWN)),
			source.words().getFirst().wouldHaveMatched());
	}

	/** Queries both entry points and requires the same record on the telemetry root. */
	@Nonnull
	private static EntityExplanation compare(@Nonnull Evita evita, @Nonnull EvitaClient client, @Nonnull Query query) {
		final EntityExplanation embedded = evita.queryCatalog(CATALOG, session -> {
			return readExplanation(session, query);
		});
		final EntityExplanation remote = client.queryCatalog(CATALOG, session -> {
			return readExplanation(session, query);
		});
		assertEquals(embedded, remote);
		return remote;
	}

	/** Reads the explanation for the named keys from the root of the response telemetry. */
	@Nonnull
	private static EntityExplanation readExplanation(@Nonnull EvitaSessionContract session, @Nonnull Query query) {
		final QueryTelemetry telemetry =
			session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final EntityExplanation record = telemetry.getExplainedEntities();
		assertNotNull(record);
		return record;
	}
}
