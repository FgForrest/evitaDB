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

package io.evitadb.core.query.extraResult;

import io.evitadb.api.exception.EntityLocaleMissingException;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.require.AttributeContent;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.HierarchyContent;
import io.evitadb.api.query.require.ReferenceContent;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.extraResult.translator.reference.AssociatedDataContentTranslator;
import io.evitadb.core.query.extraResult.translator.reference.AttributeContentTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.indexSelection.TargetIndexes;
import io.evitadb.dataType.Scope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Exercises producer discovery and the body-request walk of {@link ExtraResultPlanningVisitor} with a mocked
 * planning context and index/filter dependencies.
 *
 * The focus is the interaction between the `lastReturnedProducer` cache and the predicate-aware
 * overload: a match selected by a narrow predicate must NOT poison subsequent class-only lookups,
 * which need to return the first-registered producer of the class (insertion-ordered).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("ExtraResultPlanningVisitor")
@Tag(ENGINE)
@Tag(QUERY)
class ExtraResultPlanningVisitorTest {

	/**
	 * Builds a visitor wired against mocked dependencies. `QueryPlanningContext#getScopes` returns a
	 * single live scope so the constructor completes without NPEs.
	 */
	@Nonnull
	private static ExtraResultPlanningVisitor buildVisitor() {
		final QueryPlanningContext queryContext = mock(QueryPlanningContext.class);
		when(queryContext.getScopes()).thenReturn(Set.of(Scope.LIVE));
		return buildVisitor(queryContext);
	}

	/**
	 * Builds a visitor with the supplied planning context and mocks for the remaining dependencies.
	 *
	 * @param queryContext the planning context, whose `getScopes` answer becomes the scope set of the root scope
	 * @return the visitor with only its root scope pushed
	 */
	@Nonnull
	private static ExtraResultPlanningVisitor buildVisitor(@Nonnull QueryPlanningContext queryContext) {
		final TargetIndexes<?> indexes = mock(TargetIndexes.class);
		final Formula formula = mock(Formula.class);
		final FilterByVisitor filterByVisitor = mock(FilterByVisitor.class);
		return new ExtraResultPlanningVisitor(
			queryContext, indexes, formula, filterByVisitor, null
		);
	}

	@Test
	@DisplayName("locale readers derive once per fetch activation and full body readers derive fresh requests")
	void shouldReuseDerivationOnlyWithinFetchActivationForLocaleReaders() {
		final QueryPlanningContext context = mock(QueryPlanningContext.class);
		final EvitaRequest root = mock(EvitaRequest.class);
		final EvitaRequest outerBody = mock(EvitaRequest.class);
		final EvitaRequest innerBody = mock(EvitaRequest.class);
		final EntitySchemaContract schema = mock(EntitySchemaContract.class);
		final EntityFetch inner = entityFetch(attributeContentAll(), associatedDataContentAll());
		final ReferenceContent left = referenceContent("left", inner);
		final ReferenceContent right = referenceContent("right", inner);
		final EntityFetch outer = entityFetch(left, right);
		when(context.getScopes()).thenReturn(Set.of(Scope.LIVE));
		when(context.getEvitaRequest()).thenReturn(root);
		when(root.deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(outer))).thenReturn(outerBody);
		when(outerBody.deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(inner))).thenReturn(innerBody);
		final ExtraResultPlanningVisitor visitor = buildVisitor(context);

		visitor.executeEntityFetchInContext(outer, () -> schema, () -> {
			for (final ReferenceContent reference : new ReferenceContent[]{left, right}) {
				visitor.executeInContext(reference, () -> null, () -> schema, () ->
					visitor.executeEntityFetchInContext(inner, () -> schema, () -> {
						AttributeContentTranslator.verifyAttributes(
							schema, null, schema, attributeContentAll(), visitor
						);
						AssociatedDataContentTranslator.verifyAssociatedData(
							associatedDataContentAll(), schema, visitor
						);
						return null;
					})
				);
			}
			verify(root).deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(outer));
			verify(outerBody, times(2)).deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(inner));
			visitor.getEntityFetchRequest(hierarchyContent());
			verify(root, times(2)).deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(outer));
			return null;
		});
	}

	/**
	 * Exercises full-body reads and changes to processing scopes while the locale readers have a cached request.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Body request reuse")
	class BodyRequestReuse {

		/** Checks that the hierarchy reader derives the enclosing body and its ancestry afresh. */
		@Test
		@DisplayName("Hierarchy reads a fresh body inside a warmed nested fetch")
		void shouldDeriveFreshHierarchyBodyInsideWarmedNestedFetch() {
			final QueryPlanningContext context = mock(QueryPlanningContext.class);
			final EvitaRequest root = mock(EvitaRequest.class);
			final EvitaRequest cachedOuterBody = mock(EvitaRequest.class);
			final EvitaRequest cachedNestedBody = mock(EvitaRequest.class);
			final EvitaRequest freshOuterBody = mock(EvitaRequest.class);
			final EvitaRequest freshNestedBody = mock(EvitaRequest.class);
			final EntitySchemaContract schema = mock(EntitySchemaContract.class);
			final HierarchyContent hierarchy = hierarchyContent(stopAt(node(filterBy(entityPrimaryKeyInSet(1)))));
			final EntityFetch nested = entityFetch(attributeContentAll(), hierarchy);
			final ReferenceContent reference = referenceContent("parent", nested);
			final EntityFetch outer = entityFetch(reference);
			when(context.getScopes()).thenReturn(Set.of(Scope.LIVE));
			when(context.getEvitaRequest()).thenReturn(root);
			when(root.deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(outer)))
				.thenReturn(cachedOuterBody, freshOuterBody);
			when(cachedOuterBody.deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(nested)))
				.thenReturn(cachedNestedBody);
			when(cachedNestedBody.getRequiredLocales()).thenReturn(Set.of(Locale.ENGLISH));
			when(freshOuterBody.deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(nested)))
				.thenReturn(freshNestedBody);
			final ExtraResultPlanningVisitor visitor = buildVisitor(context);

			visitor.executeEntityFetchInContext(outer, () -> schema, () ->
				visitor.executeInContext(reference, () -> null, () -> schema, () ->
					visitor.executeEntityFetchInContext(nested, () -> schema, () -> {
						assertTrue(visitor.isBodyLocaleAvailable());
						assertSame(freshNestedBody, visitor.getEntityFetchRequest(hierarchy));
						assertTrue(visitor.isBodyLocaleAvailable());
						return null;
					})
				)
			);
			verify(root, times(2)).deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(outer));
			verify(cachedOuterBody).deriveCopyWith(isNull(), any(FilterBy.class), isNull(), same(nested));
		}

		/** Checks that processing scopes affect attribute uniqueness independently of the body's locale. */
		@Test
		@DisplayName("Narrowing scopes reuses the body locale and rechecks attribute uniqueness")
		void shouldReuseBodyLocaleWhenProcessingScopesChange() {
			final QueryPlanningContext context = mock(QueryPlanningContext.class);
			final EvitaRequest root = spy(new EvitaRequest(
				query(collection("item"), filterBy(scope(Scope.LIVE, Scope.ARCHIVED))),
				OffsetDateTime.now(), EntityReference.class, null
			));
			final EntitySchemaContract schema = mock(EntitySchemaContract.class);
			final EntityAttributeSchemaContract attribute = mock(EntityAttributeSchemaContract.class);
			final AttributeContent content = attributeContent("name");
			final EntityFetch fetch = entityFetch(content);
			final Set<Scope> queryScopes = root.getScopes();
			when(context.getScopes()).thenReturn(queryScopes);
			when(context.getEvitaRequest()).thenReturn(root);
			when(schema.getAttributes()).thenReturn(Map.of("name", attribute));
			when(attribute.isLocalized()).thenReturn(true);
			when(attribute.isUniqueInScope(Scope.LIVE)).thenReturn(true);
			final ExtraResultPlanningVisitor visitor = buildVisitor(context);

			visitor.executeEntityFetchInContext(fetch, () -> schema, () -> {
				AttributeContentTranslator.verifyAttributes(schema, null, schema, content, visitor);
				visitor.getProcessingScope().doWithScope(Scope.ARCHIVED, () -> {
					assertEquals(Set.of(Scope.ARCHIVED), visitor.getProcessingScope().getScopes());
					final EvitaRequest freshBody = visitor.getEntityFetchRequest(content);
					// Processing scopes govern uniqueness. Body locale comes from the request and the fetch.
					assertNull(freshBody.getRequiredLocales());
					assertNull(freshBody.getImplicitLocale());
					assertFalse(visitor.isBodyLocaleAvailable());
					assertThrows(EntityLocaleMissingException.class, () ->
						AttributeContentTranslator.verifyAttributes(schema, null, schema, content, visitor)
					);
					return null;
				});
				AttributeContentTranslator.verifyAttributes(schema, null, schema, content, visitor);
				return null;
			});
			verify(root, times(2)).deriveCopyWith(eq("item"), any(FilterBy.class), isNull(), same(fetch));
		}
	}

	/**
	 * Test double implementing {@link ExtraResultProducer} that also carries an integer tag so the
	 * tests can write narrow predicates selecting a specific instance.
	 */
	private static final class TaggedProducer implements ExtraResultProducer {
		private final int tag;

		TaggedProducer(final int tag) {
			this.tag = tag;
		}

		int tag() {
			return this.tag;
		}

		@Override
		public <T extends Serializable> EvitaResponseExtraResult fabricate(@Nonnull QueryExecutionContext context) {
			throw new UnsupportedOperationException("Not implemented for test double");
		}

		@Nonnull
		@Override
		public String getDescription() {
			return "TaggedProducer(" + this.tag + ")";
		}
	}

	@Nested
	@DisplayName("Predicate overload must not poison the class-only lookup cache")
	class CacheIsolationBetweenOverloads {

		@Test
		@DisplayName("should return the first registered producer on class-only lookup even after a narrow predicate selected the second")
		void shouldReturnFirstRegisteredProducerOnClassOnlyLookupWhenPredicateEarlierSelectedSecond() {
			final ExtraResultPlanningVisitor visitor = buildVisitor();
			final TaggedProducer first = new TaggedProducer(1);
			final TaggedProducer second = new TaggedProducer(2);
			visitor.registerProducer(first);
			visitor.registerProducer(second);

			// narrow predicate hits the second producer
			final Predicate<TaggedProducer> narrow = p -> p.tag() == 2;
			final TaggedProducer narrowed = visitor.findExistingProducer(TaggedProducer.class, narrow);
			assertSame(second, narrowed, "narrow predicate must locate the second producer");

			// class-only lookup must still honour insertion order — if the predicate overload had
			// updated `lastReturnedProducer`, this would erroneously return `second`
			final TaggedProducer classOnly = visitor.findExistingProducer(TaggedProducer.class);
			assertSame(first, classOnly, "class-only lookup must return the first producer");
			assertNotSame(second, classOnly, "class-only lookup must not return the predicate-selected producer");
		}

		@Test
		@DisplayName("should return the cached instance on repeated class-only lookups for a single registered producer")
		void shouldReturnCachedInstanceOnRepeatedClassOnlyLookupsForSingleProducer() {
			final ExtraResultPlanningVisitor visitor = buildVisitor();
			final TaggedProducer only = new TaggedProducer(1);
			visitor.registerProducer(only);

			assertSame(only, visitor.findExistingProducer(TaggedProducer.class));
			// second call hits the cache path
			assertSame(only, visitor.findExistingProducer(TaggedProducer.class));
		}

		@Test
		@DisplayName("should return null and keep the class-only cache intact when predicate matches no producer")
		void shouldReturnNullAndKeepClassOnlyCacheIntactWhenPredicateMatchesNoProducer() {
			final ExtraResultPlanningVisitor visitor = buildVisitor();
			final TaggedProducer first = new TaggedProducer(1);
			final TaggedProducer second = new TaggedProducer(2);
			visitor.registerProducer(first);
			visitor.registerProducer(second);

			final TaggedProducer nothing = visitor.findExistingProducer(TaggedProducer.class, p -> p.tag() == 999);
			assertNull(nothing);

			// cache must still return the first producer for the class-only lookup
			assertSame(first, visitor.findExistingProducer(TaggedProducer.class));
		}
	}
}
