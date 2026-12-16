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

package io.evitadb.api.functional.reference;

import io.evitadb.api.CatalogContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.core.Evita;
import io.evitadb.core.exception.AttributeNotFilterableException;
import io.evitadb.dataType.Scope;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.assertSameRefusal;
import static io.evitadb.api.functional.reference.EmptyQueryTestSupport.execute;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FACET;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises schema checks of facet target predicates in queries that match nothing.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Facet target filters in empty queries")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(FACET)
class EmptyQueryFacetLocaleFunctionalTest {
	/** Dataset whose product collection holds no rows. */
	private static final String EMPTY = "facetLocaleEmptyProducts";
	/** Dataset whose product references the brand. */
	private static final String POPULATED = "facetLocaleLiveProducts";
	private static final String PRODUCT = "Product";
	private static final String BRAND = "Brand";
	private static final String TAG = "Tag";
	/** Faceted reference of the brand to the hierarchical tag. */
	private static final String TAG_REFERENCE = "tag";
	private static final String CODE = "code";
	private static final String NOTE = "note";
	private static final String MATCH = "match";
	/** Refusal fragment naming the non-filterable tag attribute. */
	private static final String NOTE_REFUSAL = "Attribute with name `" + NOTE + "` in entity `" + TAG + "`";

	/** Builds an empty product collection pointing to populated brands and tags. */
	@DataSet(value = EMPTY, destroyAfterClass = true)
	void setUpEmpty(@Nonnull Evita evita) {
		setUp(evita, false);
	}

	/** Adds a product with a brand reference to the same fixture. */
	@DataSet(value = POPULATED, destroyAfterClass = true)
	void setUpPopulated(@Nonnull Evita evita) {
		setUp(evita, true);
	}

	/** The invalid facet target predicate must be refused even when the owner reference has no type index. */
	@Test
	@DisplayName("Refuses the same nested facet predicate on both owner collections")
	void shouldRefuseNestedFacetPredicateWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		assertSameRefusal(empty, populated, productQuery(NOTE), AttributeNotFilterableException.class, NOTE_REFUSAL);
	}

	/** The empty pass must refuse an invalid facet filter on a populated collection. */
	@ParameterizedTest(name = "locale and target filter conjunctive: {0}")
	@ValueSource(booleans = {true, false})
	@DisplayName("Refuses the facet predicate after a mandatory sibling proves the query empty")
	void shouldRefuseFacetPredicateWhenSiblingReferenceHasNoMatches(
		boolean conjunctive,
		@Nonnull @UseDataSet(POPULATED) Evita evita
	) {
		final FilterConstraint facet = conjunctive ? localeFacet(NOTE) : facetHaving(
			TAG_REFERENCE, or(entityLocaleEquals(Locale.ENGLISH), entityHaving(attributeEquals(NOTE, MATCH)))
		);
		final Query withoutSibling = query(collection(BRAND), filterBy(facet), require(entityFetch()));
		final Query withMandatorySibling = query(
			collection(BRAND),
			filterBy(referenceHaving("unused", entityPrimaryKeyInSet(1)), facet),
			require(entityFetch())
		);
		assertSameRefusal(
			evita, withoutSibling, evita, withMandatorySibling, AttributeNotFilterableException.class, NOTE_REFUSAL
		);
	}

	/** The valid nested predicate must contribute the same whole deltas to each collection. */
	@Test
	@DisplayName("Records the same capability requests with and without product rows")
	void shouldCountNestedFacetCapabilityWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final Map<CapabilityKey, Long> emptyBefore = requestedCounts(empty);
		final Map<CapabilityKey, Long> liveBefore = requestedCounts(populated);
		assertEquals(1, execute(populated, productQuery(CODE)).getTotalRecordCount());
		assertEquals(0, execute(empty, productQuery(CODE)).getTotalRecordCount());

		final Map<CapabilityKey, Long> liveDelta = requestedDelta(populated, liveBefore);
		assertEquals(1L, liveDelta.get(new CapabilityKey(
			TAG, ElementKind.ATTRIBUTE, null, CODE, Capability.FILTERABLE, Scope.LIVE
		)));
		assertEquals(liveDelta, requestedDelta(empty, emptyBefore));
	}

	/** Refuses an invalid inclusion or exclusion filter on the hierarchical facet target. */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Refuses a hierarchical facet child filter when the owner collection is empty")
	void shouldRefuseFacetChildPredicateWhenOwnerCollectionIsEmpty(
		boolean include,
		@Nonnull @UseDataSet(EMPTY) Evita empty,
		@Nonnull @UseDataSet(POPULATED) Evita populated
	) {
		final FilterConstraint childPredicate = attributeEquals(NOTE, MATCH);
		final FilterConstraint facet = facetHaving(
			TAG_REFERENCE,
			entityHaving(attributeEquals(CODE, MATCH)),
			include ? includingChildrenHaving(childPredicate) : includingChildrenExcept(childPredicate)
		);
		assertSameRefusal(empty, populated, productQuery(facet), AttributeNotFilterableException.class, NOTE_REFUSAL);
	}

	/** Defines the shared schemas and populates the facet indexes. */
	private static void setUp(@Nonnull Evita evita, boolean withProduct) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(TAG).withoutGeneratedPrimaryKey().withHierarchy()
				.withAttribute(CODE, String.class, AttributeSchemaEditor::filterable)
				.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(TAG, 1).setAttribute(CODE, MATCH));

			session.defineEntitySchema(BRAND).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("label", String.class, AttributeSchemaEditor::localized)
				.withReferenceToEntity(TAG_REFERENCE, TAG, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning().faceted())
				.withReferenceToEntity("unused", TAG, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(BRAND, 1)
				.setAttribute("label", Locale.ENGLISH, "brand").setReference(TAG_REFERENCE, 1));

			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey()
				.withReferenceToEntity("brand", BRAND, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			if (withProduct) {
				session.upsertEntity(session.createNewEntity(PRODUCT, 1).setReference("brand", 1));
			}
		});
	}

	/** Builds the same query for both product collections. */
	@Nonnull
	private static Query productQuery(@Nonnull String attribute) {
		return productQuery(localeFacet(attribute));
	}

	/** Looks up products by a facet on the referenced brand. */
	@Nonnull
	private static Query productQuery(@Nonnull FilterConstraint facet) {
		return query(
			collection(PRODUCT),
			filterBy(referenceHaving("brand", entityHaving(scope(Scope.LIVE), facet))),
			require(entityFetch())
		);
	}

	/** Builds a facet predicate combining an owner locale with a target attribute. */
	@Nonnull
	private static FilterConstraint localeFacet(@Nonnull String attribute) {
		return facetHaving(
			TAG_REFERENCE, entityLocaleEquals(Locale.ENGLISH), entityHaving(attributeEquals(attribute, MATCH))
		);
	}

	/** Reads all request counters from the public capability statistics. */
	@Nonnull
	private static Map<CapabilityKey, Long> requestedCounts(@Nonnull Evita evita) {
		final CatalogContract catalog = evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final Map<CapabilityKey, Long> counts = new HashMap<>();
		for (final String type : List.of(PRODUCT, BRAND, TAG)) {
			for (final SchemaCapabilityUsageStatistics stat : catalog.getCollectionForEntity(type)
				.orElseThrow().listCapabilityUsage()) {
				counts.put(new CapabilityKey(
					stat.entityType(), stat.elementKind(), stat.containerName(), stat.elementName(),
					stat.capability(), stat.scope()
				), stat.requestedCount());
			}
		}
		return counts;
	}

	/** Keeps the complete set of nonzero counter changes. */
	@Nonnull
	private static Map<CapabilityKey, Long> requestedDelta(
		@Nonnull Evita evita, @Nonnull Map<CapabilityKey, Long> before
	) {
		final Map<CapabilityKey, Long> result = requestedCounts(evita);
		result.replaceAll((key, count) -> count - before.getOrDefault(key, 0L));
		result.values().removeIf(count -> count == 0L);
		return result;
	}

	/** Identifies one public capability statistics row. */
	private record CapabilityKey(
		String type, ElementKind kind, String container, String name, Capability capability, Scope scope
	) {
	}
}
