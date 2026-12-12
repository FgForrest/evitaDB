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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.Arrays;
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

	/** Runs the case with identical schemas in all selection modes and a fresh set of request counters. */
	private void withFixture(
		@Nonnull Selection selection, @Nonnull Consumer<Evita> test
	) {
		final TestPaths paths = createTestPaths("BodyRequestPlanningFunctionalTest");
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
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
			test.accept(evita);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Builds the same require tree around the indexed filter for the chosen selection. */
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

	/** Pins the exact exception and all request-count deltas on a refusal. */
	private static void assertRefusal(
		@Nonnull Evita evita, @Nonnull Query query, @Nonnull Class<? extends RuntimeException> expectedType,
		@Nonnull String expectedMessage
	) {
		final Map<String, Map<SchemaCapabilityKey, Long>> before = requestedCounts(evita);
		final RuntimeException exception = assertThrowsExactly(expectedType, () -> execute(evita, query));
		assertEquals(expectedMessage, exception.getMessage());
		assertEquals(Map.of(), requestedCountsSince(evita, before));
	}

	/** Confirms the planner route, fetched content and full capability delta on the successful sibling. */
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

	/** Checks whether any planning step selected the empty stand-in indexes. */
	private static boolean usedStandInIndexes(@Nonnull QueryTelemetry telemetry) {
		return Arrays.stream(telemetry.getArguments())
			.anyMatch(arg -> arg.contains(QueryPlanner.CONSTRAINT_CHECK_INDEX_DESCRIPTION))
			|| telemetry.getSteps().stream().anyMatch(BodyRequestPlanningFunctionalTest::usedStandInIndexes);
	}

	/** Executes the query using the embedded session. */
	@Nonnull
	private static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
	}

	/** Snapshots the catalog registry and every collection registry. */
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

	/** Reads every request counter in the given registry. */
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

	/** Measures every registry delta, treating absent capabilities as zero. */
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
