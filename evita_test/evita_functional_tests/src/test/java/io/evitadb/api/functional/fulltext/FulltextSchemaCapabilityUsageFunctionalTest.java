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

import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.UpsertAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.dataType.Scope;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry.UsageEntry;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the schema capability counters through real fulltext queries, writes and management calls.
 */
@Tag(ENGINE)
@Tag(FULLTEXT)
@Tag(MANAGEMENT)
@DisplayName("Fulltext schema capability usage")
class FulltextSchemaCapabilityUsageFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "fulltextUsage";
	private static final String PRODUCT = "product";
	private static final String BLOCK = "block";
	private static final String BLOCKS = "blocks";
	private static final String TAGS = "tags";
	private static final String TEXT = "description";
	private static final String UNWRITTEN = "unwritten";
	private static final String CODE = "code";
	private static final String BODY = "body";
	private static final String TERM = "cedar";
	private static final String SEARCH = TERM + " ";

	private static final Field PRODUCT_ATTRIBUTE = new Field(PRODUCT, ElementKind.ATTRIBUTE, null, TEXT, LIVE);
	private static final Field PRODUCT_DATA = new Field(PRODUCT, ElementKind.ASSOCIATED_DATA, null, TEXT, LIVE);
	private static final Field UNWRITTEN_ATTRIBUTE = new Field(PRODUCT, ElementKind.ATTRIBUTE, null, UNWRITTEN, LIVE);
	private static final Field TAG_ATTRIBUTE = new Field(PRODUCT, ElementKind.ATTRIBUTE, TAGS, TEXT, LIVE);
	private static final Field BLOCK_REFERENCE_ATTRIBUTE =
		new Field(PRODUCT, ElementKind.ATTRIBUTE, BLOCKS, TEXT, LIVE);
	private static final Field BLOCK_ATTRIBUTE = new Field(BLOCK, ElementKind.ATTRIBUTE, null, TEXT, LIVE);
	private static final Field BLOCK_DATA = new Field(BLOCK, ElementKind.ASSOCIATED_DATA, null, BODY, LIVE);

	private TestPaths paths;
	private Evita evita;

	/** Allocates independent catalog paths for each scenario. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("FulltextSchemaCapabilityUsageFunctionalTest");
	}

	/** Closes the catalog and releases its paths. */
	@AfterEach
	void tearDown() {
		if (this.evita != null) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/** Every selector counts precisely the fields whose schema declaration it selects. */
	@Test
	@DisplayName("Counts plain, named, wildcard, reference-body and composed searches once per query")
	void shouldCountEachSelectedFieldOncePerQuery() {
		startCatalog(true);
		writeProduct();
		assertRequest(textMatches(SEARCH), PRODUCT_ATTRIBUTE, PRODUCT_DATA, UNWRITTEN_ATTRIBUTE, TAG_ATTRIBUTE,
			BLOCK_REFERENCE_ATTRIBUTE, BLOCK_ATTRIBUTE, BLOCK_DATA);
		assertRequest(textMatches(SEARCH, inAttribute(TEXT)), PRODUCT_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inAttributeAll()), PRODUCT_ATTRIBUTE, UNWRITTEN_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inAssociatedData(TEXT)), PRODUCT_DATA);
		assertRequest(textMatches(SEARCH, inAssociatedDataAll()), PRODUCT_DATA);
		assertRequest(textMatches(SEARCH, inReference(TAGS, inAttribute(TEXT))), TAG_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inReference(TAGS, inAttributeAll())), TAG_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inReference(TAGS)), TAG_ATTRIBUTE);
		assertRequest(referenceHaving(BLOCKS, textMatches(SEARCH)), BLOCK_REFERENCE_ATTRIBUTE);
		assertRequest(referenceHaving(BLOCKS, textMatches(SEARCH, inAttribute(TEXT))), BLOCK_REFERENCE_ATTRIBUTE);
		assertRequest(referenceHaving(BLOCKS, textMatches(SEARCH, inAttributeAll())), BLOCK_REFERENCE_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inReference(BLOCKS, inEntity(inAttribute(TEXT)))), BLOCK_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inReference(BLOCKS, inEntity(inAttributeAll()))), BLOCK_ATTRIBUTE);
		assertRequest(textMatches(SEARCH, inReference(BLOCKS, inEntity(inAssociatedData(BODY)))), BLOCK_DATA);
		assertRequest(textMatches(SEARCH, inReference(BLOCKS, inEntity(inAssociatedDataAll()))), BLOCK_DATA);
		assertRequest(textMatches(SEARCH, inReference(BLOCKS, inEntity())), BLOCK_ATTRIBUTE, BLOCK_DATA);
		assertRequest(
			and(textMatches(SEARCH, inAttribute(TEXT)), textMatches(TERM + " " + SEARCH, inAttribute(TEXT))),
			PRODUCT_ATTRIBUTE
		);
	}

	/**
	 * Ranking by `relevanceText` reads only the fields its `textMatches` has already requested, and a reference itself
	 * never carries the searchable capability.
	 */
	@Test
	@DisplayName("Adds no request for relevanceText and reports no searchable reference row")
	void shouldAddNoRequestForRelevanceTextAndNoReferenceKindRow() {
		startCatalog(true);
		writeProduct();
		final Map<Field, Long> before = requestedCounts();

		assertEquals(1, count(
			textMatches(SEARCH, inAttribute(TEXT)), relevanceText(attributeWeight(TEXT, BigDecimal.TWO))
		));

		assertEquals(Map.of(PRODUCT_ATTRIBUTE, 1L), requestedSince(before));
		assertTrue(searchableRows().stream().noneMatch(row -> row.elementKind() == ElementKind.REFERENCE));
	}

	/**
	 * A query over the empty collection is planned in constraint check mode, which reads no index and still records
	 * the same requested rows as the plan over data, including across a reference body and composition.
	 */
	@Test
	@DisplayName("Records the same requested rows in constraint check mode over an empty collection")
	void shouldCountSearchableRequestsEquallyWhenOwnerCollectionIsEmpty() {
		startCatalog(true);
		final FilterConstraint constraint = and(
			textMatches(SEARCH, inAttribute(TEXT), inAssociatedData(TEXT), inReference(BLOCKS, inEntity())),
			referenceHaving(BLOCKS, textMatches(SEARCH, inAttributeAll()))
		);
		final Map<Field, Long> emptyBefore = requestedCounts();
		assertEquals(0, count(constraint, null));
		final Map<Field, Long> emptyDelta = requestedSince(emptyBefore);

		writeProduct();
		final Map<Field, Long> populatedBefore = requestedCounts();
		assertEquals(1, count(constraint, null));
		final Map<Field, Long> populatedDelta = requestedSince(populatedBefore);
		assertEquals(
			Map.of(PRODUCT_ATTRIBUTE, 1L, PRODUCT_DATA, 1L, BLOCK_REFERENCE_ATTRIBUTE, 1L,
				BLOCK_ATTRIBUTE, 1L, BLOCK_DATA, 1L),
			populatedDelta
		);
		assertEquals(populatedDelta, emptyDelta);
	}

	/** A wildcard over both scopes requests each field in exactly the scopes whose schema makes it searchable. */
	@Test
	@DisplayName("Counts a wildcard over both scopes only in the scopes declaring each field")
	void shouldCountWildcardRequestOnlyInScopesDeclaringTheField() {
		startCatalog(true);
		writeProduct();
		final Map<Field, Long> before = requestedCounts();

		final int matched = count(query(collection(PRODUCT), filterBy(
			scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches(SEARCH, inAttributeAll())
		)));

		assertEquals(1, matched);
		assertEquals(
			Map.of(PRODUCT_ATTRIBUTE, 1L, PRODUCT_ATTRIBUTE.in(ARCHIVED), 1L, UNWRITTEN_ATTRIBUTE, 1L),
			requestedSince(before)
		);
	}

	/** The selection is recorded before the shortcut that answers a locale the schema does not declare. */
	@Test
	@DisplayName("Counts a request in a locale the schema does not declare")
	void shouldCountRequestWhenLocaleIsNotInSchema() {
		startCatalog(true);
		writeProduct();
		final Map<Field, Long> before = requestedCounts();

		final int matched = count(query(collection(PRODUCT), filterBy(
			entityLocaleEquals(Locale.GERMAN), textMatches(SEARCH, inAttribute(TEXT))
		)));

		assertEquals(0, matched);
		assertEquals(Map.of(PRODUCT_ATTRIBUTE, 1L), requestedSince(before));
	}

	/** Attribute and associated data updates are deduplicated across locales and reference rows. */
	@Test
	@DisplayName("Counts writes, removals and scope moves and prunes a withdrawn field")
	void shouldCountEachMaintainedFieldOncePerMutation() {
		startCatalog(true);
		assertUpdates(LIVE, 0, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);
		writeProduct();
		assertUpdates(LIVE, 1, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);

		updateProduct(builder -> setProductValues(builder, TERM));
		assertUpdates(LIVE, 1, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);
		updateProduct(builder -> setProductValues(builder, "maple"));
		assertUpdates(LIVE, 2, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);

		updateProduct(builder -> builder.removeAttribute(TEXT, Locale.ENGLISH)
			.removeAssociatedData(TEXT, Locale.ENGLISH).removeReference(TAGS, 1));
		assertUpdates(LIVE, 3, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);
		updateProduct(builder -> builder.updateReference(TAGS, 2, ref -> ref.removeAttribute(TEXT, Locale.FRENCH)));
		assertUpdates(LIVE, 4, TAG_ATTRIBUTE);

		updateProduct(builder -> setProductValues(builder, TERM));
		assertUpdates(LIVE, 4, PRODUCT_ATTRIBUTE, PRODUCT_DATA);
		assertUpdates(LIVE, 5, TAG_ATTRIBUTE);
		this.evita.updateCatalog(CATALOG, session -> {
			session.archiveEntity(PRODUCT, 1);
		});
		assertUpdates(LIVE, 5, PRODUCT_ATTRIBUTE, PRODUCT_DATA);
		assertUpdates(LIVE, 6, TAG_ATTRIBUTE);
		assertUpdates(ARCHIVED, 1, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);
		assertUpdates(LIVE, 0, UNWRITTEN_ATTRIBUTE);
		final Map<Field, Long> before = requestedCounts();
		final Query bothScopes = query(collection(PRODUCT), filterBy(
			scope(LIVE, ARCHIVED), entityLocaleEquals(Locale.ENGLISH), textMatches(SEARCH, inAttribute(TEXT))
		));
		assertEquals(1, this.evita.queryCatalog(CATALOG, session -> {
			return session.queryListOfEntityReferences(bothScopes);
		}).size());
		assertEquals(Map.of(PRODUCT_ATTRIBUTE, 1L, PRODUCT_ATTRIBUTE.in(ARCHIVED), 1L), requestedSince(before));

		this.evita.updateCatalog(CATALOG, session -> {
			session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
				.withAssociatedData(TEXT, String.class, data -> data.nonSearchableInScope(ARCHIVED)).updateVia(session);
		});
		assertTrue(searchableRows().stream().noneMatch(row -> Field.of(row).equals(PRODUCT_DATA.in(ARCHIVED))));
		assertUpdates(LIVE, 5, PRODUCT_DATA);
		assertUpdates(ARCHIVED, 1, PRODUCT_ATTRIBUTE);
	}

	/**
	 * The entity builder drops a value equal to the stored one, so only a raw mutation reaches the engine with it, and
	 * the engine itself must not count rewriting the indexed value it already holds.
	 */
	@Test
	@DisplayName("Does not count a raw upsert of an identical searchable value")
	void shouldNotCountRawUpsertOfIdenticalSearchableValue() {
		startCatalog(true);
		writeProduct();

		upsertRawEnglishValues(TERM);
		assertUpdates(LIVE, 1, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);

		upsertRawEnglishValues("maple");
		assertUpdates(LIVE, 2, PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE);
	}

	/** A write that maintains no fulltext index updates no searchable row. */
	@Test
	@DisplayName("Does not count a write of a non-searchable attribute")
	void shouldNotCountWriteOfNonSearchableAttribute() {
		startCatalog(true);
		writeProduct();
		final Map<Field, Long> before = updatedCounts();

		updateProduct(builder -> builder.setAttribute(CODE, "A-1"));

		assertEquals(Map.of(), updatedSince(before));
	}

	/** Deleting an entity removes every searchable value it held, each field once. */
	@Test
	@DisplayName("Counts each searchable field a deleted entity held once")
	void shouldCountEachHeldFieldOnceWhenEntityIsDeleted() {
		startCatalog(true);
		writeProduct();
		final Map<Field, Long> before = updatedCounts();

		this.evita.updateCatalog(CATALOG, session -> {
			session.deleteEntity(PRODUCT, 1);
		});

		assertEquals(
			Map.of(PRODUCT_ATTRIBUTE, 1L, PRODUCT_DATA, 1L, TAG_ATTRIBUTE, 1L, BLOCK_REFERENCE_ATTRIBUTE, 1L),
			updatedSince(before)
		);
	}

	/** With tracking disabled the declared rows remain visible and carry no measurements. */
	@Test
	@DisplayName("Keeps searchable declarations visible with tracking disabled")
	void shouldReportSearchableRowsAsUnmeasuredWhenTrackingIsDisabled() {
		startCatalog(false);
		writeProduct();
		assertEquals(1, count(textMatches(SEARCH), null));
		final List<SchemaCapabilityUsageStatistics> rows = searchableRows();
		assertFalse(rows.isEmpty());
		assertTrue(rows.stream().map(Field::of).toList().containsAll(
			List.of(PRODUCT_ATTRIBUTE, PRODUCT_DATA, TAG_ATTRIBUTE, BLOCK_REFERENCE_ATTRIBUTE, BLOCK_ATTRIBUTE)));
		for (final SchemaCapabilityUsageStatistics row : rows) {
			assertFalse(row.measured(), row::toString);
			assertEquals(0L, row.requestedCount(), row::toString);
			assertEquals(0L, row.updatedCount(), row::toString);
			assertNull(row.lastRequestedAt(), row::toString);
			assertNull(row.lastUpdatedAt(), row::toString);
		}
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(CATALOG);
		for (final String type : List.of(PRODUCT, BLOCK)) {
			for (final UsageEntry entry : catalog.getCollectionForEntityInternal(type).orElseThrow()
				.getUsageRegistry().listUsages()) {
				if (entry.key().capability() == Capability.SEARCHABLE) {
					assertEquals(0L, entry.usage().getRequestedCount(), entry.key()::toString);
					assertEquals(0L, entry.usage().getUpdatedCount(), entry.key()::toString);
				}
			}
		}
	}

	/**
	 * Creates a catalog with a composed target and tag attributes maintained solely for fulltext, and one product
	 * attribute that is filterable but not searchable.
	 *
	 * @param tracking whether to collect usage statistics on this engine
	 */
	private void startCatalog(boolean tracking) {
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths)
			.server(ServerOptions.builder().usageStatisticsTracking(tracking).build()).build());
		this.evita.defineCatalog(CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(BLOCK).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute(TEXT, String.class, attr -> attr.localized().searchable())
				.withAssociatedData(BODY, String.class, data -> data.localized().searchable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(BLOCK, 1)
				.setAttribute(TEXT, Locale.ENGLISH, TERM).setAssociatedData(BODY, Locale.ENGLISH, TERM));
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH, Locale.FRENCH)
				.withAttribute(TEXT, String.class,
					attr -> attr.localized().nullable().filterable().searchableInScope(Scope.values()))
				.withAttribute(UNWRITTEN, String.class, attr -> attr.localized().nullable().searchable())
				.withAttribute(CODE, String.class, attr -> attr.nullable().filterable())
				.withAssociatedData(TEXT, String.class,
					data -> data.localized().nullable().searchableInScope(Scope.values()))
				.withReferenceTo(TAGS, "externalTag", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(Scope.values()).withAttribute(TEXT, String.class,
						attr -> attr.localized().nullable().searchableInScope(Scope.values())))
				.withReferenceToEntity(BLOCKS, BLOCK, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioning().searchableThrough(COMPOSITION)
						.withAttribute(TEXT, String.class, attr -> attr.localized().nullable().searchable()))
				.updateVia(session);
		});
	}

	/** Inserts a product with values in multiple locales and references. */
	private void writeProduct() {
		this.evita.updateCatalog(CATALOG, session -> {
			final EntityBuilder builder = session.createNewEntity(PRODUCT, 1);
			setProductValues(builder, TERM);
			builder.setReference(BLOCKS, 1, ref -> ref.setAttribute(TEXT, Locale.ENGLISH, TERM));
			session.upsertEntity(builder);
		});
	}

	/**
	 * Upserts an edit of the product with all fields and references available to its builder.
	 *
	 * @param change edit to apply to the existing entity
	 */
	private void updateProduct(@Nonnull Consumer<EntityBuilder> change) {
		this.evita.updateCatalog(CATALOG, session -> {
			final EntityBuilder builder = session.getEntity(PRODUCT, 1, entityFetchAllContent())
				.orElseThrow().openForWrite();
			change.accept(builder);
			session.upsertEntity(builder);
		});
	}

	/**
	 * Upserts the English value of the product attribute, the associated data and the first tag row through one raw
	 * entity mutation, which reaches the engine even when the value equals the stored one.
	 *
	 * @param value text to write in each of the three fields
	 */
	private void upsertRawEnglishValues(@Nonnull String value) {
		this.evita.updateCatalog(CATALOG, session -> {
			session.applyMutation(new EntityUpsertMutation(
				PRODUCT, 1, EntityExistence.MUST_EXIST,
				new UpsertAttributeMutation(new AttributeKey(TEXT, Locale.ENGLISH), value),
				new UpsertAssociatedDataMutation(new AssociatedDataKey(TEXT, Locale.ENGLISH), value),
				new ReferenceAttributeMutation(
					new ReferenceKey(TAGS, 1),
					new UpsertAttributeMutation(new AttributeKey(TEXT, Locale.ENGLISH), value)
				)
			));
		});
	}

	/**
	 * Writes localized attributes and associated data and two tag rows.
	 *
	 * @param builder mutable product
	 * @param value text to write in each value
	 */
	private static void setProductValues(@Nonnull EntityBuilder builder, @Nonnull String value) {
		builder.setAttribute(TEXT, Locale.ENGLISH, value).setAttribute(TEXT, Locale.FRENCH, value)
			.setAssociatedData(TEXT, Locale.ENGLISH, value).setAssociatedData(TEXT, Locale.FRENCH, value)
			.setReference(TAGS, 1, ref -> ref.setAttribute(TEXT, Locale.ENGLISH, value))
			.setReference(TAGS, 2, ref -> ref.setAttribute(TEXT, Locale.ENGLISH, value)
				.setAttribute(TEXT, Locale.FRENCH, value));
	}

	/**
	 * Executes one query and verifies the exact set of searchable rows incremented once.
	 *
	 * @param filter text predicate to execute
	 * @param expected fields that should be counted
	 */
	private void assertRequest(@Nonnull FilterConstraint filter, @Nonnull Field... expected) {
		final Map<Field, Long> before = requestedCounts();
		assertEquals(1, count(filter, null), filter::toString);
		final Map<Field, Long> expectedCounts = CollectionUtils.createHashMap(expected.length);
		for (final Field field : expected) {
			expectedCounts.put(field, 1L);
		}
		assertEquals(expectedCounts, requestedSince(before), filter::toString);
	}

	/**
	 * Runs a fulltext query with optional ranking.
	 *
	 * @param filter text predicate to execute
	 * @param ordering ranking constraint or null for default order
	 * @return count of matching products
	 */
	private int count(@Nonnull FilterConstraint filter, @Nullable OrderConstraint ordering) {
		return count(query(collection(PRODUCT), filterBy(entityLocaleEquals(Locale.ENGLISH), filter),
			ordering == null ? null : orderBy(ordering)));
	}

	/**
	 * Runs a complete query, for one that sets its own locale or scopes.
	 *
	 * @param query query to execute
	 * @return count of matching entities
	 */
	private int count(@Nonnull Query query) {
		return this.evita.queryCatalog(CATALOG, session -> {
			return session.queryListOfEntityReferences(query).size();
		});
	}

	/**
	 * Checks the maintenance counter of each specified field in the given scope.
	 *
	 * @param scope scope to inspect
	 * @param expected expected number of logical entity mutations
	 * @param fields identities whose counters are checked
	 */
	private void assertUpdates(@Nonnull Scope scope, long expected, @Nonnull Field... fields) {
		final List<SchemaCapabilityUsageStatistics> rows = searchableRows();
		for (final Field field : fields) {
			final Field scoped = field.in(scope);
			final SchemaCapabilityUsageStatistics row = rows.stream().filter(it -> Field.of(it).equals(scoped))
				.findFirst().orElseThrow(() -> new AssertionError("Missing usage for " + scoped));
			assertEquals(expected, row.updatedCount(), scoped::toString);
		}
	}

	/**
	 * Reads the reported searchable rows of both fixture collections.
	 *
	 * @return declared searchable capabilities and their counters
	 */
	@Nonnull
	private List<SchemaCapabilityUsageStatistics> searchableRows() {
		return List.of(PRODUCT, BLOCK).stream()
			.flatMap(type -> this.evita.management().listCapabilityUsage(CATALOG, type).stream())
			.filter(row -> row.capability() == Capability.SEARCHABLE)
			.toList();
	}

	/**
	 * Records the current request count for each declared field.
	 *
	 * @return snapshot of measured requests, including zero counts
	 */
	@Nonnull
	private Map<Field, Long> requestedCounts() {
		return counts(SchemaCapabilityUsageStatistics::requestedCount);
	}

	/**
	 * Calculates the request delta for the query that ran after the snapshot.
	 *
	 * @param before request counters before the query
	 * @return nonzero increments keyed by field and scope
	 */
	@Nonnull
	private Map<Field, Long> requestedSince(@Nonnull Map<Field, Long> before) {
		return delta(before, requestedCounts());
	}

	/**
	 * Records the current update count for each declared field.
	 *
	 * @return snapshot of measured updates, including zero counts
	 */
	@Nonnull
	private Map<Field, Long> updatedCounts() {
		return counts(SchemaCapabilityUsageStatistics::updatedCount);
	}

	/**
	 * Calculates the update delta for the mutation that ran after the snapshot.
	 *
	 * @param before update counters before the mutation
	 * @return nonzero increments keyed by field and scope
	 */
	@Nonnull
	private Map<Field, Long> updatedSince(@Nonnull Map<Field, Long> before) {
		return delta(before, updatedCounts());
	}

	/**
	 * Records one counter of each declared field.
	 *
	 * @param counter counter read from each searchable row
	 * @return snapshot of the counter, including zero counts
	 */
	@Nonnull
	private Map<Field, Long> counts(@Nonnull ToLongFunction<SchemaCapabilityUsageStatistics> counter) {
		final Map<Field, Long> counts = CollectionUtils.createHashMap(12);
		for (final SchemaCapabilityUsageStatistics row : searchableRows()) {
			counts.put(Field.of(row), counter.applyAsLong(row));
		}
		return counts;
	}

	/**
	 * Subtracts an earlier snapshot of one counter from a later one.
	 *
	 * @param before earlier snapshot
	 * @param after later snapshot, which is changed into the delta
	 * @return nonzero increments keyed by field and scope
	 */
	@Nonnull
	private static Map<Field, Long> delta(@Nonnull Map<Field, Long> before, @Nonnull Map<Field, Long> after) {
		after.replaceAll((field, count) -> count - before.getOrDefault(field, 0L));
		after.values().removeIf(count -> count == 0L);
		return after;
	}

	/**
	 * Identifies one searchable field on one collection's usage surface.
	 *
	 * @param entityType collection declaring the field
	 * @param kind distinction between attributes and associated data
	 * @param container reference declaring the attribute, or null for direct declarations
	 * @param name canonical field name
	 * @param scope scope maintaining the field
	 */
	private record Field(
		@Nonnull String entityType, @Nonnull ElementKind kind, @Nullable String container, @Nonnull String name,
		@Nonnull Scope scope
	) {
		/**
		 * Extracts the field identity from a collection's usage row.
		 *
		 * @param row searchable capability row
		 * @return identity without counters
		 */
		@Nonnull
		private static Field of(@Nonnull SchemaCapabilityUsageStatistics row) {
			return new Field(row.entityType(), row.elementKind(), row.containerName(), row.elementName(), row.scope());
		}

		/**
		 * Finds the corresponding declaration in another scope.
		 *
		 * @param newScope scope to inspect
		 * @return same schema element in that scope
		 */
		@Nonnull
		private Field in(@Nonnull Scope newScope) {
			return new Field(this.entityType, this.kind, this.container, this.name, newScope);
		}
	}
}
