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

import io.evitadb.api.exception.AttributeNotFoundException;
import io.evitadb.api.exception.EntityLocaleMissingException;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.EntityGroupFetch;
import io.evitadb.api.query.require.ReferenceContent;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.dataType.Scope;
import io.evitadb.index.usage.SchemaCapabilityKey;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry.UsageEntry;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises body locale checks with a matching owner, an empty owner collection and a missing indexed partition.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Body request planning")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(REQUIRE)
@TestInstance(Lifecycle.PER_CLASS)
class BodyRequestPlanningFunctionalTest implements EvitaTestSupport {
	private static final String OWNER = "owner";
	private static final String TARGET = "target";
	private static final String GROUP = "targetGroup";
	private static final String LOCALE_REFUSAL =
		"Query requires localized attributes: `title`, and doesn't provide information about the locale!";
	private static final SchemaCapabilityKey ENABLED_FILTER =
		SchemaCapabilityKey.entityAttribute("enabled", Capability.FILTERABLE, Scope.LIVE);
	private static final SchemaCapabilityKey ACTIVE_FILTER =
		SchemaCapabilityKey.entityAttribute("active", Capability.FILTERABLE, Scope.LIVE);

	/**
	 * The directories of the instance of each selection, registered before the instance boots so that a failed boot
	 * is still cleaned up.
	 */
	private final Map<Selection, TestPaths> paths = new EnumMap<>(Selection.class);
	/**
	 * One instance per selection, shared by all tests. The tests only query it and compare request-count deltas, so
	 * the counts a previous test left behind do not affect them.
	 */
	private final Map<Selection, Evita> evitas = new EnumMap<>(Selection.class);

	@BeforeAll
	void setUp() {
		for (final Selection selection : Selection.values()) {
			final TestPaths selectionPaths = createTestPaths("BodyRequestPlanningFunctionalTest_" + selection);
			this.paths.put(selection, selectionPaths);
			final Evita evita = new Evita(newTestEvitaConfigurationBuilder(selectionPaths).build());
			this.evitas.put(selection, evita);
			createCatalog(evita, selection);
		}
	}

	@AfterAll
	void tearDown() {
		for (final Map.Entry<Selection, TestPaths> entry : this.paths.entrySet()) {
			final Evita evita = this.evitas.get(entry.getKey());
			try {
				if (evita != null) {
					evita.close();
				}
			} finally {
				cleanupTestPaths(entry.getValue());
			}
		}
	}

	@ParameterizedTest
	@EnumSource(Selection.class)
	@DisplayName("a shared entity fetch resolves locale separately for each reference")
	void shouldResolveSharedEntityFetchLocaleForEachReference(@Nonnull Selection selection) {
		withFixture(selection, evita -> {
			final EntityFetch body = entityFetch(attributeContent("title"), associatedDataContent("details"));
			final ReferenceContent left = referenceContent(
				"left",
				filterBy(entityLocaleEquals(Locale.ENGLISH), entityHaving(attributeEquals("active", true))),
				body
			);
			final ReferenceContent right = referenceContent("right", body);
			assertRefusal(
				evita, query(selection, left, right), EntityLocaleMissingException.class, LOCALE_REFUSAL
			);
			assertAccepted(evita, selection, query(selection, left, referenceContent(
				"right", filterBy(entityLocaleEquals(Locale.ENGLISH)), body
			)), Map.of(OWNER, Map.of(ENABLED_FILTER, 1L), TARGET, Map.of(ACTIVE_FILTER, 1L)),
				ReferenceContract::getReferencedEntity);
		});
	}

	@ParameterizedTest
	@EnumSource(Selection.class)
	@DisplayName("a shared group fetch resolves locale separately for each reference")
	void shouldResolveSharedGroupFetchLocaleForEachReference(@Nonnull Selection selection) {
		withFixture(selection, evita -> {
			final EntityGroupFetch body = entityGroupFetch(attributeContent("title"), associatedDataContent("details"));
			final ReferenceContent left = referenceContent("left", filterBy(entityLocaleEquals(Locale.ENGLISH)), body);
			assertRefusal(
				evita, query(selection, left, referenceContent("right", body)),
				EntityLocaleMissingException.class, LOCALE_REFUSAL
			);
			assertAccepted(evita, selection, query(selection, left, referenceContent(
				"right", filterBy(groupHaving(entityLocaleEquals(Locale.ENGLISH))), body
			)), Map.of(OWNER, Map.of(ENABLED_FILTER, 1L)), ReferenceContract::getGroupEntity);
		});
	}

	@ParameterizedTest
	@EnumSource(Selection.class)
	@DisplayName("the entity body and the group body of one reference resolve their locales separately")
	void shouldResolveEntityAndGroupBodyLocaleOfOneReferenceSeparately(@Nonnull Selection selection) {
		withFixture(selection, evita -> {
			final EntityFetch entityBody = entityFetch(attributeContent("title"), associatedDataContent("details"));
			final EntityGroupFetch groupBody =
				entityGroupFetch(attributeContent("title"), associatedDataContent("details"));
			// whichever body is planned first, one of the two directions catches its locale leaking into the other
			assertRefusal(
				evita, query(selection, referenceContent(
					"left", filterBy(entityHaving(entityLocaleEquals(Locale.ENGLISH))), entityBody, groupBody
				)),
				EntityLocaleMissingException.class, LOCALE_REFUSAL
			);
			assertRefusal(
				evita, query(selection, referenceContent(
					"left", filterBy(groupHaving(entityLocaleEquals(Locale.ENGLISH))), entityBody, groupBody
				)),
				EntityLocaleMissingException.class, LOCALE_REFUSAL
			);
			final FilterBy bothLocales = filterBy(
				entityHaving(entityLocaleEquals(Locale.ENGLISH)), groupHaving(entityLocaleEquals(Locale.ENGLISH))
			);
			assertAccepted(evita, selection, query(selection,
				referenceContent("left", bothLocales, entityBody, groupBody),
				referenceContent("right", bothLocales, entityBody, groupBody)
			), Map.of(OWNER, Map.of(ENABLED_FILTER, 1L)), ReferenceContract::getGroupEntity);
		});
	}

	@ParameterizedTest
	@EnumSource(Selection.class)
	@DisplayName("a failing reference row filter precedes the shared body's locale refusal")
	void shouldReportRowFilterFirstWhenBodyAlsoHasNoLocale(@Nonnull Selection selection) {
		withFixture(selection, evita -> {
			final EntityFetch body = entityFetch(attributeContent("title"));
			assertRefusal(
				evita, query(selection,
					referenceContent("left", filterBy(entityLocaleEquals(Locale.ENGLISH)), body),
					referenceContent("right", filterBy(attributeEquals("unknown", true)), body)
				),
				AttributeNotFoundException.class,
				"Attribute with name `unknown` is not present in schema of reference `right` of entity `owner`."
			);
		});
	}

	/**
	 * Runs the case against the shared instance of the selection.
	 *
	 * @param selection the owner data and indexed partition the case plans against
	 * @param test      the case, receiving the instance of the selection
	 */
	private void withFixture(
		@Nonnull Selection selection, @Nonnull Consumer<Evita> test
	) {
		test.accept(this.evitas.get(selection));
	}

	/**
	 * Creates the catalog with identical schemas in all selection modes and the owner data of the selection.
	 *
	 * @param evita     the instance of the selection
	 * @param selection decides whether the owner exists; the empty-owner selection creates none
	 */
	private static void createCatalog(@Nonnull Evita evita, @Nonnull Selection selection) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			for (final String type : List.of(TARGET, GROUP)) {
				session.defineEntitySchema(type)
					.withoutGeneratedPrimaryKey()
					.withLocale(Locale.ENGLISH)
					.withAttribute("title", String.class, whichIs -> whichIs.localized().nullable())
					.withAttribute("active", Boolean.class, whichIs -> whichIs.filterable().nullable())
					.withAssociatedData("details", String.class, whichIs -> whichIs.localized().nullable())
					.updateVia(session);
				session.createNewEntity(type, 1)
					.setAttribute("title", Locale.ENGLISH, "Title")
					.setAttribute("active", true)
					.setAssociatedData("details", Locale.ENGLISH, "Details")
					.upsertVia(session);
			}
			session.defineEntitySchema(OWNER)
				.withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH)
				.withAttribute("enabled", Boolean.class, whichIs -> whichIs.filterable().nullable())
				.withAttribute("caption", String.class, whichIs -> whichIs.localized().nullable())
				.withReferenceToEntity("gate", TARGET, Cardinality.ZERO_OR_ONE,
					whichIs -> whichIs.indexedForFilteringAndPartitioning())
				.withReferenceToEntity("left", TARGET, Cardinality.ZERO_OR_ONE,
					whichIs -> whichIs.withGroupTypeRelatedToEntity(GROUP))
				.withReferenceToEntity("right", TARGET, Cardinality.ZERO_OR_ONE,
					whichIs -> whichIs.withGroupTypeRelatedToEntity(GROUP))
				.updateVia(session);
			if (selection != Selection.EMPTY_OWNER) {
				session.createNewEntity(OWNER, 1)
					.setAttribute("enabled", true)
					.setAttribute("caption", Locale.ENGLISH, "Owner")
					.setReference("gate", 1)
					.setReference("left", 1, whichIs -> whichIs.setGroup(1))
					.setReference("right", 1, whichIs -> whichIs.setGroup(1))
					.upsertVia(session);
			}
		});
	}

	/**
	 * Builds the same require tree around the indexed filter for the chosen selection.
	 *
	 * @param selection the selection; the missing-partition one filters by a gate target no owner references
	 * @param refs      the reference contents of the owner's entity fetch
	 * @return the owner query with telemetry
	 */
	@Nonnull
	private static Query query(@Nonnull Selection selection, @Nonnull ReferenceContent... refs) {
		return Query.query(
			collection(OWNER),
			filterBy(
				referenceHaving("gate", entityPrimaryKeyInSet(selection == Selection.MISSING_PARTITION ? 2 : 1)),
				attributeEquals("enabled", true)
			),
			require(entityFetch(refs), queryTelemetry())
		);
	}

	/**
	 * Pins the exact exception and all request-count deltas on a refusal.
	 *
	 * @param evita           the instance to query
	 * @param query           the query expected to be refused
	 * @param expectedType    the exact type of the refusal
	 * @param expectedMessage the exact message of the refusal
	 */
	private static void assertRefusal(
		@Nonnull Evita evita, @Nonnull Query query, @Nonnull Class<? extends RuntimeException> expectedType,
		@Nonnull String expectedMessage
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> before = requestedCounts(evita);
		final RuntimeException exception = assertThrowsExactly(expectedType, () -> execute(evita, query));
		assertEquals(expectedMessage, exception.getMessage());
		assertEquals(Map.of(), requestedCountsSince(evita, before));
	}

	/**
	 * Confirms the planner route, fetched content and full capability delta on the successful sibling.
	 *
	 * @param evita     the instance to query
	 * @param selection decides the expected record count and whether the stand-in indexes are used
	 * @param query     the query expected to be accepted
	 * @param expected  the expected request-count delta per registry name, capabilities with no delta left out
	 * @param getBody   selects the body of the `left` and of the `right` reference whose English title and details
	 *                  are checked when the owner matches
	 */
	private static void assertAccepted(
		@Nonnull Evita evita, @Nonnull Selection selection, @Nonnull Query query,
		@Nonnull Map<String, Map<SchemaCapabilityKey, Long>> expected,
		@Nonnull Function<ReferenceContract, Optional<SealedEntity>> getBody
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> before = requestedCounts(evita);
		final EvitaResponse<SealedEntity> response = execute(evita, query);
		assertEquals(selection == Selection.MATCHING ? 1 : 0, response.getRecordData().size());
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		assertEquals(selection != Selection.MATCHING, usedStandInIndexes(telemetry));
		assertEquals(expected, requestedCountsSince(evita, before));
		if (selection == Selection.MATCHING) {
			final SealedEntity owner = response.getRecordData().getFirst();
			for (final String name : List.of("left", "right")) {
				final SealedEntity body = owner.getReference(name, 1).flatMap(getBody).orElseThrow();
				assertEquals("Title", body.getAttribute("title", Locale.ENGLISH));
				assertEquals("Details", body.getAssociatedData("details", Locale.ENGLISH));
			}
		}
	}

	/**
	 * Checks whether any planning step selected the empty stand-in indexes.
	 *
	 * @param telemetry the telemetry step to search together with its nested steps
	 * @return true when the step or any nested step names the stand-in indexes
	 */
	private static boolean usedStandInIndexes(@Nonnull QueryTelemetry telemetry) {
		return Arrays.stream(telemetry.getArguments())
			.anyMatch(arg -> arg.contains(QueryPlanner.CONSTRAINT_CHECK_INDEX_DESCRIPTION))
			|| telemetry.getSteps().stream().anyMatch(BodyRequestPlanningFunctionalTest::usedStandInIndexes);
	}

	/**
	 * Executes the query using the embedded session.
	 *
	 * @param evita the instance to query
	 * @param query the query to execute
	 * @return the response with sealed entities
	 */
	@Nonnull
	private static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
	}

	/**
	 * Snapshots the catalog registry and every collection registry.
	 *
	 * @param evita the instance whose registries are read
	 * @return the non-zero request counts keyed by the catalog or entity type name of the registry
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> requestedCounts(@Nonnull Evita evita) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		return Map.of(
			TEST_CATALOG, requestedCounts(catalog.getUsageRegistry()),
			OWNER, requestedCounts(catalog.getCollectionForEntityInternal(OWNER).orElseThrow().getUsageRegistry()),
			TARGET, requestedCounts(catalog.getCollectionForEntityInternal(TARGET).orElseThrow().getUsageRegistry()),
			GROUP, requestedCounts(catalog.getCollectionForEntityInternal(GROUP).orElseThrow().getUsageRegistry())
		);
	}

	/**
	 * Reads every request counter in the given registry.
	 *
	 * @param registry the usage registry of the catalog or of one collection
	 * @return the request count of each capability requested at least once
	 */
	@Nonnull
	private static Map<SchemaCapabilityKey, Long> requestedCounts(@Nonnull SchemaCapabilityUsageRegistry registry) {
		final Map<SchemaCapabilityKey, Long> counts = new HashMap<>();
		for (final UsageEntry entry : registry.listUsages()) {
			if (entry.usage().getRequestedCount() != 0L) {
				counts.put(entry.key(), entry.usage().getRequestedCount());
			}
		}
		return counts;
	}

	/**
	 * Measures every registry delta, treating absent capabilities as zero.
	 *
	 * @param evita  the instance whose registries are read
	 * @param before the snapshot taken by {@link #requestedCounts(Evita)} before the query
	 * @return the non-zero deltas per registry name, registries without any delta left out
	 */
	@Nonnull
	private static Map<String, Map<SchemaCapabilityKey, Long>> requestedCountsSince(
		@Nonnull Evita evita, @Nonnull Map<String, Map<SchemaCapabilityKey, Long>> before
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> after = new HashMap<>(requestedCounts(evita));
		after.forEach((name, counts) -> {
			before.get(name).forEach((key, prior) -> counts.merge(key, -prior, Long::sum));
			counts.values().removeIf(count -> count == 0L);
		});
		after.values().removeIf(Map::isEmpty);
		return after;
	}

	/**
	 * Selects the owner data and indexed partition available to planning.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	enum Selection {
		MATCHING, EMPTY_OWNER, MISSING_PARTITION
	}
}
