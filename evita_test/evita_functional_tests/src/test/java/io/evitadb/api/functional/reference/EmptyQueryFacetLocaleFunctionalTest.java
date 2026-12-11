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
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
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

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FACET;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises schema checks of facet target predicates in queries that match nothing. */
@DisplayName("Facet target filters in empty queries")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(FACET)
class EmptyQueryFacetLocaleFunctionalTest {
	/** Builds an empty product collection pointing to populated brands and tags. */
	@DataSet(value = "facetLocaleEmptyProducts", destroyAfterClass = true)
	void setUpEmpty(@Nonnull Evita evita) {
		setUp(evita, false);
	}

	/** Adds a product with a brand reference to the same fixture. */
	@DataSet(value = "facetLocaleLiveProducts", destroyAfterClass = true)
	void setUpPopulated(@Nonnull Evita evita) {
		setUp(evita, true);
	}

	/** The invalid facet target predicate must be refused even when the owner reference has no type index. */
	@Test
	@DisplayName("Refuses the same nested facet predicate on both owner collections")
	void shouldRefuseNestedFacetPredicateWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet("facetLocaleEmptyProducts") Evita empty,
		@Nonnull @UseDataSet("facetLocaleLiveProducts") Evita populated
	) {
		final Query query = productQuery("note");
		final String expected = assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(populated, query)
		).getMessage();
		assertTrue(expected.contains("Attribute with name `note` in entity `Tag`"), expected);
		assertEquals(expected, assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(empty, query)
		).getMessage());
	}

	/** The empty pass must refuse an invalid facet filter on a populated collection. */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Refuses the facet predicate after a mandatory sibling proves the query empty")
	void shouldRefuseFacetPredicateWhenSiblingReferenceHasNoMatches(
		boolean localeMatches,
		@Nonnull @UseDataSet("facetLocaleLiveProducts") Evita evita
	) {
		final FilterConstraint facet = localeMatches ? localeFacet("note") : facetHaving(
			"tag", or(entityLocaleEquals(Locale.ENGLISH), entityHaving(attributeEquals("note", "match")))
		);
		final Query populated = query(collection("Brand"), filterBy(facet), require(entityFetch()));
		final Query empty = query(
			collection("Brand"),
			filterBy(referenceHaving("unused", entityPrimaryKeyInSet(1)), facet),
			require(entityFetch())
		);
		final String expected = assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(evita, populated)
		).getMessage();
		assertTrue(expected.contains("Attribute with name `note` in entity `Tag`"), expected);
		assertEquals(expected, assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(evita, empty)
		).getMessage());
	}

	/** The valid nested predicate must contribute the same whole deltas to each collection. */
	@Test
	@DisplayName("Records the same capability requests with and without product rows")
	void shouldCountNestedFacetCapabilityWhenOwnerCollectionIsEmpty(
		@Nonnull @UseDataSet("facetLocaleEmptyProducts") Evita empty,
		@Nonnull @UseDataSet("facetLocaleLiveProducts") Evita populated
	) {
		final Map<CapabilityKey, Long> emptyBefore = requestedCounts(empty);
		final Map<CapabilityKey, Long> liveBefore = requestedCounts(populated);
		assertEquals(1, execute(populated, productQuery("code")).getTotalRecordCount());
		assertEquals(0, execute(empty, productQuery("code")).getTotalRecordCount());

		final Map<CapabilityKey, Long> liveDelta = requestedDelta(populated, liveBefore);
		assertEquals(1L, liveDelta.get(new CapabilityKey(
			"Tag", ElementKind.ATTRIBUTE, null, "code", Capability.FILTERABLE, Scope.LIVE
		)));
		assertEquals(liveDelta, requestedDelta(empty, emptyBefore));
	}

	/** Refuses an invalid inclusion or exclusion filter on the hierarchical facet target. */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Refuses a hierarchical facet child filter when the owner collection is empty")
	void shouldRefuseFacetChildPredicateWhenOwnerCollectionIsEmpty(
		boolean include,
		@Nonnull @UseDataSet("facetLocaleEmptyProducts") Evita empty,
		@Nonnull @UseDataSet("facetLocaleLiveProducts") Evita populated
	) {
		final FilterConstraint childPredicate = attributeEquals("note", "match");
		final FilterConstraint facet = facetHaving(
			"tag",
			entityHaving(attributeEquals("code", "match")),
			include ? includingChildrenHaving(childPredicate) : includingChildrenExcept(childPredicate)
		);
		final Query query = productQuery(facet);
		final String expected = assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(populated, query)
		).getMessage();
		assertTrue(expected.contains("Attribute with name `note` in entity `Tag`"), expected);
		assertEquals(expected, assertThrowsExactly(
			AttributeNotFilterableException.class, () -> execute(empty, query)
		).getMessage());
	}

	/** Defines the shared schemas and populates the facet indexes. */
	private static void setUp(@Nonnull Evita evita, boolean withProduct) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("Tag").withoutGeneratedPrimaryKey().withHierarchy()
				.withAttribute("code", String.class, AttributeSchemaEditor::filterable)
				.withAttribute("note", String.class, AttributeSchemaEditor::nullable)
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Tag", 1).setAttribute("code", "match"));

			session.defineEntitySchema("Brand").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("label", String.class, AttributeSchemaEditor::localized)
				.withReferenceToEntity("tag", "Tag", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning().faceted())
				.withReferenceToEntity("unused", "Tag", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("Brand", 1)
				.setAttribute("label", Locale.ENGLISH, "brand").setReference("tag", 1));

			session.defineEntitySchema("Product").withoutGeneratedPrimaryKey()
				.withReferenceToEntity("brand", "Brand", Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning())
				.updateVia(session);
			if (withProduct) {
				session.upsertEntity(session.createNewEntity("Product", 1).setReference("brand", 1));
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
			collection("Product"),
			filterBy(referenceHaving("brand", entityHaving(scope(Scope.LIVE), facet))),
			require(entityFetch())
		);
	}

	/** Builds a facet predicate combining an owner locale with a target attribute. */
	@Nonnull
	private static FilterConstraint localeFacet(@Nonnull String attribute) {
		return facetHaving(
			"tag", entityLocaleEquals(Locale.ENGLISH), entityHaving(attributeEquals(attribute, "match"))
		);
	}

	/** Runs the query through the public session API. */
	@Nonnull
	private static EvitaResponse<SealedEntity> execute(@Nonnull Evita evita, @Nonnull Query query) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.query(query, SealedEntity.class);
		});
	}

	/** Reads all request counters from the public capability statistics. */
	@Nonnull
	private static Map<CapabilityKey, Long> requestedCounts(@Nonnull Evita evita) {
		final CatalogContract catalog = evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final Map<CapabilityKey, Long> counts = new HashMap<>();
		for (final String type : List.of("Product", "Brand", "Tag")) {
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
