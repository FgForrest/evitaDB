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
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.EmptyReason;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.QueryWord;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchOutcome;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.SearchPreparation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.TermExpansion;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.VariantLane;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.WordInGroup;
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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.externalApi.TextMatchingTelemetryApiTestSupport.*;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises text-matching telemetry through the Java client's real gRPC connection. */
@ExtendWith(EvitaParameterResolver.class)
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("gRPC text-matching telemetry")
class GrpcTextMatchingTelemetryFunctionalTest {
	/** Shared searchable catalog served by the gRPC API. */
	private static final String DATA_SET = "GrpcTextMatchingTelemetry";

	/**
	 * Supplies each query with a name for the parameterized test output and the check its record must pass.
	 *
	 * @return the five telemetry requests with their labels and checks
	 */
	@Nonnull
	private static Stream<Arguments> grpcTextMatchingTelemetryQueries() {
		return Stream.of(
			telemetryCase("rich search", RICH, GrpcTextMatchingTelemetryFunctionalTest::assertRich),
			telemetryCase("exact rows only", EXACT_ONLY, GrpcTextMatchingTelemetryFunctionalTest::assertExactOnly),
			telemetryCase("record not requested", NOT_ASKED, GrpcTextMatchingTelemetryFunctionalTest::assertAbsent),
			telemetryCase("no text search", NO_TEXT, GrpcTextMatchingTelemetryFunctionalTest::assertNoSearches),
			telemetryCase(
				"search matches nothing", EMPTY, GrpcTextMatchingTelemetryFunctionalTest::assertMatchesNothing
			)
		);
	}

	/**
	 * Gives a case's check its type, which a method reference passed straight to {@link Arguments#of} would lack.
	 *
	 * @param description label shown for the request
	 * @param query request sent to both sessions
	 * @param check assertions on the record the Java client returned
	 * @return the arguments of one parameterized invocation
	 */
	@Nonnull
	private static Arguments telemetryCase(
		@Nonnull String description, @Nonnull Query query, @Nonnull Consumer<TextMatchingExplanation> check
	) {
		return Arguments.of(description, query, check);
	}

	/**
	 * Queries telemetry through either session implementation.
	 *
	 * @param session embedded or remote session connected to the fixture catalog
	 * @param query query whose telemetry to read
	 * @return the text-matching record, or null when the response did not carry it
	 */
	@Nullable
	private static TextMatchingExplanation readTextMatchingTelemetry(
		@Nonnull EvitaSessionContract session, @Nonnull Query query
	) {
		final QueryTelemetry telemetry =
			session.query(query, EntityReference.class).getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		return telemetry.getTextMatching();
	}

	/**
	 * Returns the preparation detail of the first search, failing when the record or the detail is missing.
	 *
	 * @param record record returned for a prepared search
	 * @return detail of the first search
	 */
	@Nonnull
	private static SearchPreparation firstPreparation(@Nullable TextMatchingExplanation record) {
		assertNotNull(record);
		final SearchPreparation preparation = record.searches().getFirst().preparation();
		assertNotNull(preparation);
		return preparation;
	}

	/**
	 * Checks that a query without the text-matching requirement carries no record.
	 *
	 * @param record record returned for the query
	 */
	private static void assertAbsent(@Nullable TextMatchingExplanation record) {
		assertNull(record);
	}

	/**
	 * Checks that a requested record is present even when the query has no text search.
	 *
	 * @param record record returned for the query
	 */
	private static void assertNoSearches(@Nullable TextMatchingExplanation record) {
		assertNotNull(record);
		assertTrue(record.searches().isEmpty());
	}

	/**
	 * Checks that a search in a locale the schema lacks matches nothing and names that reason.
	 *
	 * @param record record returned for the query
	 */
	private static void assertMatchesNothing(@Nullable TextMatchingExplanation record) {
		assertNotNull(record);
		assertEquals(SearchOutcome.MATCHES_NOTHING, record.searches().getFirst().outcome());
		assertEquals(EmptyReason.LOCALE_NOT_IN_SCHEMA, record.searches().getFirst().emptyReason());
	}

	/**
	 * Checks that the prepared search exercised all the fixture's expansion paths.
	 *
	 * @param record record returned for the rich search
	 */
	private static void assertRich(@Nullable TextMatchingExplanation record) {
		final SearchPreparation preparation = firstPreparation(record);
		final List<WordInGroup> groups = preparation.words().stream().flatMap(word -> word.groups().stream()).toList();
		assertTrue(preparation.groups().stream().anyMatch(group -> group.through() == null));
		assertTrue(preparation.groups().stream().anyMatch(group -> group.through() != null));
		assertTrue(preparation.budget().stream().anyMatch(pass -> pass.lifting() != null));
		assertTrue(groups.stream().flatMap(group -> group.expansions().stream()).anyMatch(row -> row.lift() != null));
		assertTrue(groups.stream().flatMap(group -> group.expansions().stream())
			.anyMatch(row -> row.lift() == null && row.places().size() == 2 &&
				!row.places().getFirst().equals(row.places().getLast())));
		assertTrue(groups.stream().flatMap(group -> group.variants().stream())
			.anyMatch(variant -> variant.from() == FulltextVariantOrigin.SYNONYM));
		assertTrue(groups.stream().anyMatch(group -> group.expansions().stream()
			.anyMatch(row -> !row.term().equals(group.variants().get(row.variant()).term()))));
		assertTrue(preparation.words().stream().anyMatch(word -> word.text().equals("cosst") &&
			word.groups().stream().flatMap(group -> group.expansions().stream())
				.anyMatch(row -> row.kind() == FulltextTermExactness.FUZZY && row.term().equals("cost"))));
		assertTrue(preparation.words().stream().anyMatch(QueryWord::unfinished));
		assertTrue(groups.stream().flatMap(group -> group.variants().stream())
			.anyMatch(variant -> variant.lane() == VariantLane.FRAGMENT));
		assertTrue(groups.stream().anyMatch(group -> !group.cap().isEmpty()));
	}

	/**
	 * Checks that the query parameter kept exact rows and counted omitted inexact rows.
	 *
	 * @param record record returned for the search with the listing limit set to zero
	 */
	private static void assertExactOnly(@Nullable TextMatchingExplanation record) {
		final SearchPreparation preparation = firstPreparation(record);
		final List<WordInGroup> groups = preparation.words().stream().flatMap(word -> word.groups().stream()).toList();
		final List<TermExpansion> expansions = groups.stream().flatMap(group -> group.expansions().stream()).toList();
		assertFalse(expansions.isEmpty());
		assertTrue(expansions.stream().allMatch(row -> row.kind() == FulltextTermExactness.EXACT));
		assertTrue(groups.stream().anyMatch(group -> !group.omitted().isEmpty()));
	}

	/**
	 * Creates the catalog in the engine underlying the gRPC server.
	 *
	 * @param evita embedded engine for the dataset
	 */
	@DataSet(value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE})
	void createTextMatchingTelemetryDataSet(@Nonnull Evita evita) {
		createTextMatchingTelemetryCatalog(evita);
	}

	/**
	 * Compares the exact record returned through each session for every request.
	 *
	 * @param description label shown for the request
	 * @param query request sent to both sessions
	 * @param check assertions specific to the request, run on the record the Java client returned
	 * @param evita embedded engine with the test catalog
	 * @param client Java client connected to the gRPC server for that engine
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("grpcTextMatchingTelemetryQueries")
	@UseDataSet(DATA_SET)
	@DisplayName("Returns the embedded text-matching record through the Java client")
	void shouldMatchEmbeddedTextMatchingTelemetry(
		@Nonnull String description, @Nonnull Query query, @Nonnull Consumer<TextMatchingExplanation> check,
		@Nonnull Evita evita, @Nonnull EvitaClient client
	) {
		final TextMatchingExplanation embedded = evita.queryCatalog(CATALOG, session -> {
			return readTextMatchingTelemetry(session, query);
		});
		final TextMatchingExplanation remote = client.queryCatalog(CATALOG, session -> {
			return readTextMatchingTelemetry(session, query);
		});

		assertEquals(embedded, remote, description);
		check.accept(remote);
	}
}
