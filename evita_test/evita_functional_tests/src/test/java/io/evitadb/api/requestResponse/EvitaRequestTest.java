/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

package io.evitadb.api.requestResponse;

import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.EntityScope;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.AttributeContent;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.HierarchyContent;
import io.evitadb.api.query.require.ManagedReferencesBehaviour;
import io.evitadb.api.query.require.QueryTelemetry;
import io.evitadb.api.query.require.ReferenceContent;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.query.require.SeparateEntityContentRequireContainer;
import io.evitadb.api.requestResponse.EvitaRequest.ReferenceContentKey;
import io.evitadb.api.requestResponse.EvitaRequest.RequirementContext;
import io.evitadb.api.requestResponse.EvitaRequest.ResultForm;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.filter.AttributeSpecialValue.NOT_NULL;
import static io.evitadb.api.query.require.DebugMode.VERIFY_ALTERNATIVE_INDEX_RESULTS;
import static io.evitadb.api.query.require.FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP;
import static io.evitadb.api.query.require.FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
import static io.evitadb.api.query.require.FacetRelationType.CONJUNCTION;
import static io.evitadb.api.query.require.FacetRelationType.DISJUNCTION;
import static io.evitadb.api.query.require.PriceContentMode.ALL;
import static io.evitadb.api.query.require.PriceContentMode.NONE;
import static io.evitadb.api.query.require.PriceContentMode.RESPECTING_FILTER;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.index.IndexHeapSizeAssertions.readField;
import static io.evitadb.test.TestTags.*;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link EvitaRequest} verifying lazy-memoized accessor
 * methods, pagination, entity fetch requirements, pricing,
 * facet configuration, scopes, and copy derivation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@DisplayName("EvitaRequest")
@Tag(CONTRACT)
@Tag(QUERY)
class EvitaRequestTest {

	/**
	 * Covers both nested derivation constructors and explicit overrides.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Nested locale inheritance")
	class LocaleInheritanceTest {
		/** Refusing a level must not mark its failed locale lookup as successfully memoized. */
		@Test
		@DisplayName("Refuses conflicting opinions on every lookup")
		void shouldRejectEachLookupWhenLocaleOpinionsConflict() {
			final EvitaRequest request = createRequest(query(collection("a"),
				filterBy(entityLocaleEquals(Locale.ENGLISH), entityLocaleEquals(Locale.FRENCH))));
			for (int attempt = 0; attempt < 2; attempt++) {
				final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
					request::getLocale, "Each lookup must reject the same conflicting level");
				assertTrue(error.getMessage().contains("Conflicting locales `en` and `fr`"), error.getMessage());
			}
		}

		/** An explicit override chooses the context, while contradictory predicates remain invalid. */
		@Test
		@DisplayName("Validates opinions even with an explicit locale override")
		void shouldRejectWhenOverrideAccompaniesConflictingOpinions() {
			final EvitaRequest owner = createRequest(
				query(collection("a"), filterBy(entityLocaleEquals(Locale.GERMAN)))
			);
			final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class, () ->
				owner.deriveCopyWith(
					"b", filterBy(entityLocaleEquals(Locale.ENGLISH), entityLocaleEquals(Locale.FRENCH)),
					null, Locale.GERMAN, EnumSet.of(Scope.LIVE)));
			assertTrue(error.getMessage().contains("Conflicting locales `en` and `fr`"), error.getMessage());
		}

		/** The French owner request every nested request below is derived from. */
		private final EvitaRequest owner = createRequest(
			query(collection("a"), filterBy(entityLocaleEquals(Locale.FRENCH)))
		);
		/** A nested filter naming its own English opinion. */
		private final FilterBy english = filterBy(entityLocaleEquals(Locale.ENGLISH));

		/** A body fetch derived with a filter takes that filter's own opinion over the owner's locale. */
		@Test
		@DisplayName("Fetch derivation uses the nested filter's own locale")
		void shouldUseOwnOpinionWhenDerivingFetchRequest() {
			assertEquals(Locale.ENGLISH, this.owner.deriveCopyWith("b", this.english, null, entityFetch()).getLocale(),
				"Nested fetch must use its own English opinion");
		}

		/** A nested planning request derived without an override takes its filter's own opinion. */
		@Test
		@DisplayName("Planning derivation uses the nested filter's own locale")
		void shouldUseOwnOpinionWhenDerivingPlanningRequest() {
			assertEquals(Locale.ENGLISH, this.owner.deriveCopyWith(
				"b", this.english, null, null, EnumSet.of(Scope.LIVE)
			).getLocale(), "Nested planning must use its own English opinion");
		}

		/** A level without an opinion inherits the level right above it, not the outermost one. */
		@Test
		@DisplayName("Grandchild without an opinion inherits its immediate parent")
		void shouldInheritImmediateParentWhenGrandchildHasNoOpinion() {
			final EvitaRequest child = this.owner.deriveCopyWith("b", this.english, null, null, EnumSet.of(Scope.LIVE));
			assertEquals(Locale.ENGLISH, child.deriveCopyWith("c", filterBy(attributeEquals("code", "a")),
				null, null, EnumSet.of(Scope.LIVE)).getLocale(),
				"Grandchild must inherit the immediate parent's English locale");
		}

		/** An explicit locale passed to the derivation wins over the nested filter's own opinion. */
		@Test
		@DisplayName("Explicit locale override wins over the nested filter's own locale")
		void shouldPreferExplicitLocaleOverOwnOpinion() {
			assertEquals(Locale.GERMAN, this.owner.deriveCopyWith(
				"b", this.english, null, Locale.GERMAN, EnumSet.of(Scope.LIVE)
			).getLocale());
		}

		/** An opinion that only a nested entity level names leaves the main request without a locale. */
		@Test
		@DisplayName("Nested-only locale does not become the main request's locale")
		void shouldNotPromoteNestedOnlyOpinionToMainLocale() {
			assertNull(createRequest(query(collection("a"), filterBy(referenceHaving("brand",
				entityHaving(entityLocaleEquals(Locale.ENGLISH)))))).getLocale());
		}
	}

	/** Shared timestamp for all tests. */
	private static final OffsetDateTime NOW =
		OffsetDateTime.now();

	/**
	 * Creates a basic {@link EvitaRequest} from the given
	 * query.
	 */
	@Nonnull
	private static EvitaRequest createRequest(
		@Nonnull Query q
	) {
		return new EvitaRequest(
			q, NOW, SealedEntity.class, null
		);
	}

	@Nested
	@DisplayName("Entity type resolution")
	class EntityTypeTest {

		/**
		 * Verifies entity type from collection header.
		 */
		@Test
		@DisplayName("returns type from collection")
		void shouldReturnTypeFromCollection() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals("product", request.getEntityType());
		}

		/**
		 * Verifies entity type from fallback parameter.
		 */
		@Test
		@DisplayName("returns type from fallback param")
		void shouldReturnTypeFromFallback() {
			final EvitaRequest request = new EvitaRequest(
				query(
					filterBy(
						entityPrimaryKeyInSet(1)
					)
				),
				NOW, SealedEntity.class, "category"
			);

			assertEquals(
				"category", request.getEntityType()
			);
		}

		/**
		 * Verifies null entity type when not specified.
		 */
		@Test
		@DisplayName("returns null when not specified")
		void shouldReturnNullWhenNotSpecified() {
			final EvitaRequest request = new EvitaRequest(
				query(
					filterBy(
						entityPrimaryKeyInSet(1)
					)
				),
				NOW, SealedEntity.class, null
			);

			assertNull(request.getEntityType());
		}

		/**
		 * Verifies collection header takes precedence
		 * over fallback.
		 */
		@Test
		@DisplayName(
			"collection header overrides fallback"
		)
		void shouldPreferCollectionOverFallback() {
			final EvitaRequest request = new EvitaRequest(
				query(collection("product")),
				NOW, SealedEntity.class, "ignored"
			);

			assertEquals(
				"product", request.getEntityType()
			);
		}

		/**
		 * Verifies expected type is stored.
		 */
		@Test
		@DisplayName("stores expected type")
		void shouldStoreExpectedType() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertSame(SealedEntity.class, request.getExpectedType());
		}
	}

	@Nested
	@DisplayName("Labels")
	class LabelsTest {

		/**
		 * Verifies empty labels when none specified.
		 */
		@Test
		@DisplayName("returns empty labels when none")
		void shouldReturnEmptyLabelsWhenNone() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(0, request.getLabels().length);
		}

		/**
		 * Verifies labels are extracted from head.
		 */
		@Test
		@DisplayName("returns labels from head")
		void shouldReturnLabelsFromHead() {
			final EvitaRequest request = createRequest(
				query(
					head(
						collection("product"),
						label("name", "test")
					)
				)
			);

			assertEquals(1, request.getLabels().length);
			assertEquals(
				"name",
				request.getLabels()[0].getLabelName()
			);
		}
	}

	@Nested
	@DisplayName("Locale resolution")
	class LocaleTest {

		/**
		 * Verifies null locale when not set.
		 */
		@Test
		@DisplayName("returns null when no locale set")
		void shouldReturnNullWhenNoLocale() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertNull(request.getLocale());
		}

		/**
		 * Verifies locale from entityLocaleEquals filter.
		 */
		@Test
		@DisplayName("returns locale from filter")
		void shouldReturnLocaleFromFilter() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						entityLocaleEquals(Locale.FRENCH)
					)
				)
			);

			assertEquals(Locale.FRENCH, request.getLocale());
		}

		/**
		 * Verifies implicit locale is null by default.
		 */
		@Test
		@DisplayName("implicit locale is null by default")
		void shouldReturnNullImplicitLocale() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertNull(request.getImplicitLocale());
		}

		/**
		 * Verifies implicit locale propagation via copy
		 * constructor.
		 */
		@Test
		@DisplayName("propagates implicit locale via copy")
		void shouldPropagateImplicitLocale() {
			final EvitaRequest original = createRequest(
				query(collection("product"))
			);
			final EvitaRequest copy = new EvitaRequest(
				original, Locale.GERMAN
			);

			assertEquals(
				Locale.GERMAN, copy.getImplicitLocale()
			);
		}

		/**
		 * Verifies getRequiredOrImplicitLocale falls back.
		 */
		@Test
		@DisplayName(
			"returns explicit locale over implicit"
		)
		void shouldReturnExplicitOverImplicit() {
			final EvitaRequest original = createRequest(
				query(
					collection("product"),
					filterBy(
						entityLocaleEquals(Locale.ENGLISH)
					)
				)
			);
			final EvitaRequest copy = new EvitaRequest(
				original, Locale.GERMAN
			);

			assertEquals(
				Locale.ENGLISH,
				copy.getRequiredOrImplicitLocale()
			);
		}

		/**
		 * Verifies fallback to implicit locale.
		 */
		@Test
		@DisplayName("falls back to implicit locale")
		void shouldFallBackToImplicitLocale() {
			final EvitaRequest original = createRequest(
				query(collection("product"))
			);
			final EvitaRequest copy = new EvitaRequest(
				original, Locale.JAPANESE
			);

			assertEquals(
				Locale.JAPANESE,
				copy.getRequiredOrImplicitLocale()
			);
		}

		/**
		 * Verifies required locales from dataInLocales.
		 */
		@Test
		@DisplayName("returns required locales set")
		void shouldReturnRequiredLocalesFromDataIn() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							dataInLocales(
								Locale.ENGLISH,
								Locale.FRENCH
							)
						)
					)
				)
			);

			final Set<Locale> locales =
				request.getRequiredLocales();
			assertNotNull(locales);
			assertEquals(2, locales.size());
			assertTrue(locales.contains(Locale.ENGLISH));
			assertTrue(locales.contains(Locale.FRENCH));
		}

		/**
		 * Verifies required locales falls back to filter
		 * locale when no dataInLocales.
		 */
		@Test
		@DisplayName(
			"required locales falls back to filter"
		)
		void shouldFallBackToFilterLocale() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						entityLocaleEquals(Locale.ITALIAN)
					),
					require(entityFetch())
				)
			);

			final Set<Locale> locales =
				request.getRequiredLocales();
			assertNotNull(locales);
			assertEquals(1, locales.size());
			assertTrue(locales.contains(Locale.ITALIAN));
		}
	}

	@Nested
	@DisplayName("Primary keys")
	class PrimaryKeysTest {

		/**
		 * Verifies empty keys when not specified.
		 */
		@Test
		@DisplayName("returns empty when not specified")
		void shouldReturnEmptyWhenNotSpecified() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				0, request.getPrimaryKeys().length
			);
		}

		/**
		 * Verifies keys from entityPrimaryKeyInSet.
		 */
		@Test
		@DisplayName("returns keys from filter")
		void shouldReturnKeysFromFilter() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						entityPrimaryKeyInSet(1, 2, 3)
					)
				)
			);

			assertArrayEquals(
				new int[]{1, 2, 3},
				request.getPrimaryKeys()
			);
		}
	}

	@Nested
	@DisplayName("Pagination")
	class PaginationTest {

		/**
		 * Verifies default pagination (page 1, size 20).
		 */
		@Test
		@DisplayName("defaults to page 1, size 20")
		void shouldDefaultToPage1Size20() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(1, request.getStart());
			assertEquals(20, request.getLimit());
			assertEquals(
				ResultForm.PAGINATED_LIST,
				request.getResultForm()
			);
		}

		/**
		 * Verifies explicit page pagination.
		 */
		@Test
		@DisplayName("uses explicit page")
		void shouldUseExplicitPage() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(page(3, 10))
				)
			);

			assertEquals(3, request.getStart());
			assertEquals(10, request.getLimit());
			assertEquals(
				ResultForm.PAGINATED_LIST,
				request.getResultForm()
			);
		}

		/**
		 * Verifies explicit strip pagination.
		 */
		@Test
		@DisplayName("uses explicit strip")
		void shouldUseExplicitStrip() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(strip(5, 15))
				)
			);

			assertEquals(5, request.getStart());
			assertEquals(15, request.getLimit());
			assertEquals(
				ResultForm.STRIP_LIST,
				request.getResultForm()
			);
		}

		/**
		 * Verifies that a query stating both `page` and `strip` is refused rather than silently resolved to `page`.
		 */
		@Test
		@DisplayName("refuses page combined with strip")
		void shouldRefusePageCombinedWithStrip() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(page(1, 20), strip(0, 20))
				)
			);

			// pagination is resolved lazily, on the first getter every execution path calls
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				request::getResultForm
			);

			assertTrue(
				exception.getMessage().contains("cannot combine `page` and `strip`"),
				exception.getMessage()
			);
		}

		/**
		 * Verifies empty conditional gaps by default.
		 */
		@Test
		@DisplayName("returns empty gaps by default")
		void shouldReturnEmptyGapsByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				0, request.getConditionalGaps().length
			);
		}

		/**
		 * Verifies empty gaps with strip pagination.
		 */
		@Test
		@DisplayName("returns empty gaps with strip")
		void shouldReturnEmptyGapsWithStrip() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(strip(0, 10))
				)
			);

			assertEquals(
				0, request.getConditionalGaps().length
			);
		}
	}

	@Nested
	@DisplayName("Entity fetch requirements")
	class EntityFetchTest {

		/**
		 * Verifies no entity required by default.
		 */
		@Test
		@DisplayName("not required by default")
		void shouldNotRequireEntityByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(request.isRequiresEntity());
			assertNull(request.getEntityRequirement());
		}

		/**
		 * Verifies entity required with entityFetch.
		 */
		@Test
		@DisplayName("required with entityFetch")
		void shouldRequireEntityWithFetch() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch())
				)
			);

			assertTrue(request.isRequiresEntity());
			assertNotNull(request.getEntityRequirement());
		}

		/**
		 * Verifies parent not required by default.
		 */
		@Test
		@DisplayName("parent not required by default")
		void shouldNotRequireParentByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(request.isRequiresParent());
			assertNull(request.getHierarchyContent());
		}

		/**
		 * Verifies parent required with hierarchyContent.
		 */
		@Test
		@DisplayName(
			"parent required with hierarchyContent"
		)
		void shouldRequireParentWithHierarchyContent() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							hierarchyContent()
						)
					)
				)
			);

			assertTrue(request.isRequiresParent());
			assertNotNull(request.getHierarchyContent());
		}
	}

	@Nested
	@DisplayName("Attribute requirements")
	class AttributeTest {

		/**
		 * Verifies no attributes required by default.
		 */
		@Test
		@DisplayName("not required by default")
		void shouldNotRequireAttributesByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(
				request.isRequiresEntityAttributes()
			);
			assertTrue(
				request.getEntityAttributeSet().isEmpty()
			);
		}

		/**
		 * Verifies all attributes required.
		 */
		@Test
		@DisplayName("required with attributeContentAll")
		void shouldRequireAllAttributes() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(attributeContent())
					)
				)
			);

			assertTrue(
				request.isRequiresEntityAttributes()
			);
			// empty set means "all attributes"
			assertTrue(
				request.getEntityAttributeSet().isEmpty()
			);
		}

		/**
		 * Verifies specific attributes required.
		 */
		@Test
		@DisplayName("required with specific names")
		void shouldRequireSpecificAttributes() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							attributeContent(
								"name", "code"
							)
						)
					)
				)
			);

			assertTrue(
				request.isRequiresEntityAttributes()
			);
			final Set<String> attrs =
				request.getEntityAttributeSet();
			assertEquals(2, attrs.size());
			assertTrue(attrs.contains("name"));
			assertTrue(attrs.contains("code"));
		}
	}

	@Nested
	@DisplayName("Associated data requirements")
	class AssociatedDataTest {

		/**
		 * Verifies not required by default.
		 */
		@Test
		@DisplayName("not required by default")
		void shouldNotRequireByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(
				request.isRequiresEntityAssociatedData()
			);
			assertTrue(
				request
					.getEntityAssociatedDataSet()
					.isEmpty()
			);
		}

		/**
		 * Verifies specific associated data required.
		 */
		@Test
		@DisplayName("required with specific names")
		void shouldRequireSpecific() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							associatedDataContent(
								"description"
							)
						)
					)
				)
			);

			assertTrue(
				request.isRequiresEntityAssociatedData()
			);
			assertTrue(
				request
					.getEntityAssociatedDataSet()
					.contains("description")
			);
		}

		/**
		 * Verifies all associated data required.
		 */
		@Test
		@DisplayName("required with all")
		void shouldRequireAll() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							associatedDataContent()
						)
					)
				)
			);

			assertTrue(
				request.isRequiresEntityAssociatedData()
			);
			assertTrue(
				request
					.getEntityAssociatedDataSet()
					.isEmpty()
			);
		}
	}

	@Nested
	@DisplayName("Reference requirements")
	class ReferenceTest {

		/**
		 * Verifies not required by default.
		 */
		@Test
		@DisplayName("not required by default")
		void shouldNotRequireByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(
				request.isRequiresEntityReferences()
			);
			assertTrue(
				request.getReferenceEntityFetch().isEmpty()
			);
		}

		/**
		 * Verifies all references required.
		 */
		@Test
		@DisplayName("required with referenceContentAll")
		void shouldRequireAll() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							referenceContentAll()
						)
					)
				)
			);

			assertTrue(
				request.isRequiresEntityReferences()
			);
		}

		/**
		 * Verifies specific reference required.
		 */
		@Test
		@DisplayName("required with specific name")
		void shouldRequireSpecific() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							referenceContent("brand")
						)
					)
				)
			);

			assertTrue(
				request.isRequiresEntityReferences()
			);
			assertTrue(
				request
					.getReferenceEntityFetch()
					.containsKey("brand")
			);
		}

		/**
		 * Verifies default reference requirement is null
		 * when specific references requested.
		 */
		@Test
		@DisplayName(
			"default ref requirement null for specific"
		)
		void shouldHaveNullDefaultForSpecific() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							referenceContent("brand")
						)
					)
				)
			);

			assertNull(
				request.getDefaultReferenceRequirement()
			);
		}

		/**
		 * Verifies default reference requirement for all.
		 */
		@Test
		@DisplayName("default ref requirement for all")
		void shouldHaveDefaultForAll() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							referenceContentAll()
						)
					)
				)
			);

			assertNotNull(
				request.getDefaultReferenceRequirement()
			);
		}

		/**
		 * Verifies named reference fetch map is empty
		 * by default.
		 */
		@Test
		@DisplayName("named ref fetch empty by default")
		void shouldHaveEmptyNamedRefFetch() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertTrue(
				request
					.getNamedReferenceEntityFetch()
					.isEmpty()
			);
		}
	}

	@Nested
	@DisplayName("Price requirements")
	class PriceTest {

		/**
		 * Verifies default query price mode is WITH_TAX.
		 */
		@Test
		@DisplayName("defaults to WITH_TAX")
		void shouldDefaultToWithTax() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				WITH_TAX, request.getQueryPriceMode()
			);
		}

		/**
		 * Verifies explicit price type.
		 */
		@Test
		@DisplayName("uses explicit price type")
		void shouldUseExplicitPriceType() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(priceType(WITHOUT_TAX))
				)
			);

			assertEquals(
				WITHOUT_TAX, request.getQueryPriceMode()
			);
		}

		/**
		 * Verifies no currency by default.
		 */
		@Test
		@DisplayName("no currency by default")
		void shouldHaveNoCurrencyByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertNull(request.getRequiresCurrency());
		}

		/**
		 * Verifies currency from filter.
		 */
		@Test
		@DisplayName("returns currency from filter")
		void shouldReturnCurrencyFromFilter() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						priceInCurrency(
							Currency.getInstance("EUR")
						)
					)
				)
			);

			assertSame(Currency.getInstance("EUR"), request.getRequiresCurrency());
		}

		/**
		 * Verifies that absent request validity matches absent local validity.
		 */
		@Test
		@DisplayName(
			"no price valid in time by default"
		)
		void shouldHaveNoPriceValidInByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertTrue(request.matchesRequiredPriceValidity(null));
			assertFalse(request.matchesRequiredPriceValidity(OffsetDateTime.parse("2026-03-01T00:00:00Z")));
			assertNull(request.getRequiresPriceValidIn());
		}

		/**
		 * Verifies that the request resolves and matches the normalized validity moment.
		 */
		@Test
		@DisplayName("returns price valid in from filter")
		void shouldReturnPriceValidIn() {
			// the moment carries sub-millisecond digits, which the query boundary discards
			final OffsetDateTime moment =
				OffsetDateTime.of(
					2026, 5, 20, 12, 19, 26,
					123_456_789, ZoneOffset.UTC
				);
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(priceValidIn(moment))
				)
			);

			final OffsetDateTime expected = OffsetDateTime.of(
				2026, 5, 20, 12, 19, 26, 123_000_000, ZoneOffset.UTC
			);
			assertTrue(request.matchesRequiredPriceValidity(expected));
			assertFalse(request.matchesRequiredPriceValidity(expected.plusDays(1)));
			assertFalse(request.matchesRequiredPriceValidity(null));
			assertEquals(expected, request.getRequiresPriceValidIn());
		}

		/**
		 * Verifies that a validity comparison rejects conflicting moments and strict reads still throw.
		 */
		@Test
		@DisplayName("Detects conflicting validity moments without throwing during comparison")
		void shouldKeepValidityValidationWhenMomentsConflict() {
			final OffsetDateTime first = OffsetDateTime.parse("2026-03-01T00:00:00Z");
			final OffsetDateTime second = first.plusDays(1);
			final EvitaRequest request = createRequest(query(
				collection("product"), filterBy(or(priceValidIn(first), priceValidIn(second)))
			));

			assertFalse(request.matchesRequiredPriceValidity(first));
			assertFalse(request.matchesRequiredPriceValidity(null));
			assertEquals(
				"Query can not contain more than one price validity constraints!",
				assertThrows(EvitaInvalidUsageException.class, request::getRequiresPriceValidIn).getMessage()
			);
			assertFalse(request.matchesRequiredPriceValidity(second));
		}

		/**
		 * Verifies no price lists by default.
		 */
		@Test
		@DisplayName("no price lists by default")
		void shouldHaveNoPriceListsByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(request.isRequiresPriceLists());
			assertEquals(
				0,
				request.getRequiresPriceLists().length
			);
		}

		/**
		 * Verifies price lists from filter.
		 */
		@Test
		@DisplayName("returns price lists from filter")
		void shouldReturnPriceListsFromFilter() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						priceInPriceLists(
							"basic", "vip"
						)
					)
				)
			);

			assertTrue(request.isRequiresPriceLists());
			assertArrayEquals(
				new String[]{"basic", "vip"},
				request.getRequiresPriceLists()
			);
		}

		/**
		 * Verifies that equal currencies in separate branches resolve to one context with cached list priority.
		 */
		@Test
		@Tag(PRICE)
		@DisplayName("Resolves equal currencies and caches price-list priority")
		void shouldResolveSellingPriceContextWhenCurrenciesAgree() {
			final Currency eur = Currency.getInstance("EUR");
			final EvitaRequest request = createRequest(query(
				collection("product"),
				filterBy(
					priceInPriceLists("vip", "basic"),
					or(
						and(attributeEquals("code", "a"), priceInCurrency(eur)),
						and(attributeEquals("code", "b"), priceInCurrency(eur))
					)
				)
			));

			assertTrue(request.isSellingPriceContextAvailable());
			assertSame(eur, request.getRequiresCurrency());
			assertTrue(request.isRequiresPriceLists());
			final String[] priceLists = request.getRequiresPriceLists();
			assertArrayEquals(new String[]{"vip", "basic"}, priceLists);
			assertSame(priceLists, request.getRequiresPriceLists());
			assertTrue(request.isSellingPriceContextAvailable());

			final EvitaRequest fetchRequest = request.deriveCopyWith("product", entityFetch());
			assertTrue(fetchRequest.isSellingPriceContextAvailable());
			assertSame(eur, fetchRequest.getRequiresCurrency());
			assertSame(priceLists, fetchRequest.getRequiresPriceLists());
		}

		/**
		 * Verifies that the context probe leaves currency validation to the strict accessor.
		 */
		@Test
		@Tag(PRICE)
		@DisplayName("Rejects conflicting currencies on every strict read")
		void shouldKeepCurrencyValidationWhenCurrenciesConflict() {
			final EvitaRequest request = createRequest(query(
				collection("product"),
				filterBy(priceInPriceLists("basic"), or(priceInCurrency("EUR"), priceInCurrency("CZK")))
			));

			for (int attempt = 0; attempt < 2; attempt++) {
				assertFalse(request.isSellingPriceContextAvailable());
				assertEquals(
					"Query can not contain more than one currency filtering constraints!",
					assertThrows(EvitaInvalidUsageException.class, request::getRequiresCurrency).getMessage()
				);
			}
		}

		/**
		 * Verifies that two distinct constraint occurrences are rejected even when their lists are identical.
		 *
		 * @param secondList price list in the second branch
		 */
		@ParameterizedTest(name = "Second list is {0}")
		@ValueSource(strings = {"basic", "vip"})
		@Tag(PRICE)
		@DisplayName("Rejects multiple price-list constraints on every strict read")
		void shouldKeepPriceListValidationWhenSeveralConstraintsExist(@Nonnull String secondList) {
			final EvitaRequest request = createRequest(query(
				collection("product"),
				filterBy(
					priceInCurrency("EUR"),
					or(
						and(attributeEquals("code", "a"), priceInPriceLists("basic")),
						and(attributeEquals("code", "b"), priceInPriceLists(secondList))
					)
				)
			));
			final String message = "Query can not contain more than one price in price lists filter constraints!";

			assertFalse(request.isSellingPriceContextAvailable());
			assertEquals(
				message, assertThrows(EvitaInvalidUsageException.class, request::isRequiresPriceLists).getMessage()
			);
			assertFalse(request.isSellingPriceContextAvailable());
			assertEquals(
				message, assertThrows(EvitaInvalidUsageException.class, request::getRequiresPriceLists).getMessage()
			);
		}

		/**
		 * Verifies that a price-list constraint alone does not supply a selling-price context.
		 */
		@Test
		@Tag(PRICE)
		@DisplayName("Leaves the selling-price context unavailable when currency is absent")
		void shouldLeaveSellingPriceContextUnavailableWhenCurrencyIsMissing() {
			final EvitaRequest request = createRequest(query(
				collection("product"), filterBy(priceInPriceLists("basic"))
			));

			assertFalse(request.isSellingPriceContextAvailable());
			assertNull(request.getRequiresCurrency());
			assertTrue(request.isRequiresPriceLists());
			assertArrayEquals(new String[]{"basic"}, request.getRequiresPriceLists());
		}

		/**
		 * Verifies that the strict presence accessor distinguishes omitted lists from an explicit empty constraint.
		 */
		@Test
		@Tag(PRICE)
		@DisplayName("Requires nonempty price lists for a selling-price context")
		void shouldLeaveSellingPriceContextUnavailableWhenPriceListsAreMissingOrEmpty() {
			final EvitaRequest withoutLists = createRequest(query(
				collection("product"), filterBy(priceInCurrency("EUR"))
			));
			final EvitaRequest withEmptyLists = createRequest(query(
				collection("product"), filterBy(priceInCurrency("EUR"), priceInPriceLists())
			));

			assertFalse(withoutLists.isSellingPriceContextAvailable());
			assertFalse(withoutLists.isRequiresPriceLists());
			assertEquals(0, withoutLists.getRequiresPriceLists().length);
			assertFalse(withEmptyLists.isSellingPriceContextAvailable());
			assertTrue(withEmptyLists.isRequiresPriceLists());
			assertEquals(0, withEmptyLists.getRequiresPriceLists().length);
		}

		/**
		 * Verifies entity prices mode defaults to NONE.
		 */
		@Test
		@DisplayName("entity prices defaults to NONE")
		void shouldDefaultEntityPricesToNone() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				NONE,
				request.getRequiresEntityPrices()
			);
		}

		/**
		 * Verifies entity prices mode from require.
		 */
		@Test
		@DisplayName("returns entity prices mode")
		void shouldReturnEntityPricesMode() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							priceContent(
								RESPECTING_FILTER
							)
						)
					)
				)
			);

			assertEquals(
				RESPECTING_FILTER,
				request.getRequiresEntityPrices()
			);
		}

		/**
		 * Verifies additional price lists from require.
		 */
		@Test
		@DisplayName("returns additional price lists")
		void shouldReturnAdditionalPriceLists() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(
							priceContent(
								RESPECTING_FILTER,
								"extra"
							)
						)
					)
				)
			);

			final String[] additional =
				request.getFetchesAdditionalPriceLists();
			assertTrue(additional.length > 0);
		}

		/**
		 * Retries the same invalid accompanying-price lookup on the same request.
		 */
		@Test
		@DisplayName("repeatedly rejects accompanying prices without default price lists")
		void shouldRejectAccompanyingPricesWithoutDefaultListsOnEveryRead() {
			final EvitaRequest request = createRequest(query(
				collection("product"),
				require(entityFetch(priceContentAll(), accompanyingPriceContentDefault()))
			));

			final EvitaInvalidUsageException first = assertThrows(
				EvitaInvalidUsageException.class, request::getAccompanyingPrices
			);
			assertTrue(first.getMessage().contains("Default accompanying price lists must be defined"));
			assertEquals(
				first.getMessage(),
				assertThrows(EvitaInvalidUsageException.class, request::getAccompanyingPrices).getMessage()
			);
		}

		/**
		 * Retries additional price lists before and after the companion accessor reads the invalid request.
		 */
		@Test
		@DisplayName("repeatedly rejects additional price lists after invalid accompanying prices")
		void shouldRejectAdditionalListsOnEveryReadWhenAccompanyingPricesAreInvalid() {
			final EvitaRequest request = createRequest(query(
				collection("product"),
				require(entityFetch(priceContentAll(), accompanyingPriceContentDefault()))
			));

			final EvitaInvalidUsageException first = assertThrows(
				EvitaInvalidUsageException.class, request::getFetchesAdditionalPriceLists
			);
			assertTrue(first.getMessage().contains("Default accompanying price lists must be defined"));
			assertAll(
				() -> assertEquals(
					first.getMessage(),
					assertThrows(EvitaInvalidUsageException.class, request::getAccompanyingPrices).getMessage()
				),
				() -> assertEquals(
					first.getMessage(),
					assertThrows(EvitaInvalidUsageException.class, request::getFetchesAdditionalPriceLists).getMessage()
				)
			);
		}

		/**
		 * Verifies empty accompanying prices by default.
		 */
		@Test
		@DisplayName(
			"empty accompanying prices by default"
		)
		void shouldHaveEmptyAccompanyingByDefault() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch())
				)
			);

			assertEquals(
				0,
				request.getAccompanyingPrices().length
			);
		}
	}

	@Nested
	@DisplayName("Price histogram requirement detection")
	@Tag(HISTOGRAM)
	class PriceHistogramRequestedTest {

		/**
		 * Verifies the lazy probe returns `true` when the
		 * query carries a `priceHistogram(...)` require.
		 * This is the flag read by the filter planner to opt
		 * the outer {@code LowestPriceTerminationFormula}
		 * into per-inner-record histogram collection.
		 */
		@Test
		@DisplayName(
			"returns true when priceHistogram require is present"
		)
		void shouldReturnTrueWhenPriceHistogramRequireIsPresent() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(priceHistogram(20))
				)
			);

			assertTrue(request.isPriceHistogramRequested());
		}

		/**
		 * Verifies the probe returns `false` for a filter-only
		 * query without any `priceHistogram` require — the
		 * planner must NOT flip the LP histogram flag in this
		 * case.
		 */
		@Test
		@DisplayName(
			"returns false when priceHistogram require is absent"
		)
		void shouldReturnFalseWhenPriceHistogramRequireIsAbsent() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						entityPrimaryKeyInSet(1, 2, 3)
					)
				)
			);

			assertFalse(request.isPriceHistogramRequested());
		}

		/**
		 * Verifies that the probe is memoised — two
		 * consecutive calls return the same value and do not
		 * re-parse the query. The cached boolean field is
		 * what makes the LP-construction-time read O(1).
		 */
		@Test
		@DisplayName(
			"memoises result across successive calls"
		)
		void shouldMemoiseResultAcrossCalls() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(priceHistogram(20))
				)
			);

			final boolean first = request.isPriceHistogramRequested();
			final boolean second = request.isPriceHistogramRequested();

			assertTrue(first);
			assertEquals(first, second);
		}
	}

	@Nested
	@DisplayName("Facet configuration")
	class FacetTest {

		/**
		 * Verifies default facet relation type.
		 */
		@Test
		@DisplayName("defaults to DISJUNCTION")
		void shouldDefaultToDisjunction() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				DISJUNCTION,
				request.getDefaultFacetRelationType()
			);
		}

		/**
		 * Verifies default group relation type.
		 */
		@Test
		@DisplayName("group defaults to CONJUNCTION")
		void shouldGroupDefaultToConjunction() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertEquals(
				CONJUNCTION,
				request.getDefaultGroupRelationType()
			);
		}

		/**
		 * Verifies custom facet calculation rules.
		 */
		@Test
		@DisplayName("uses custom calculation rules")
		void shouldUseCustomCalculationRules() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetCalculationRules(
							CONJUNCTION,
							DISJUNCTION
						)
					)
				)
			);

			assertEquals(
				CONJUNCTION,
				request.getDefaultFacetRelationType()
			);
			assertEquals(
				DISJUNCTION,
				request.getDefaultGroupRelationType()
			);
		}

		/**
		 * Verifies facet group conjunction is empty
		 * when not specified.
		 */
		@Test
		@DisplayName("empty conjunction by default")
		void shouldHaveEmptyConjunctionByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertTrue(
				request
					.getFacetGroupConjunction("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isEmpty()
			);
		}

		/**
		 * Verifies facet group conjunction setup.
		 */
		@Test
		@DisplayName("returns conjunction for reference")
		void shouldReturnConjunction() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsConjunction("brand")
					)
				)
			);

			assertTrue(
				request
					.getFacetGroupConjunction("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isPresent()
			);
		}

		/**
		 * Verifies facet group disjunction is empty
		 * when not specified.
		 */
		@Test
		@DisplayName("empty disjunction by default")
		void shouldHaveEmptyDisjunctionByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertTrue(
				request
					.getFacetGroupDisjunction("brand", WITH_DIFFERENT_GROUPS)
					.isEmpty()
			);
		}

		/**
		 * Verifies facet group disjunction setup.
		 */
		@Test
		@DisplayName(
			"returns disjunction for reference"
		)
		void shouldReturnDisjunction() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsDisjunction(
							"category"
						)
					)
				)
			);

			assertTrue(
				request
					.getFacetGroupDisjunction("category", WITH_DIFFERENT_GROUPS)
					.isPresent()
			);
		}

		/**
		 * Verifies facet group negation empty by default.
		 */
		@Test
		@DisplayName("empty negation by default")
		void shouldHaveEmptyNegationByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertTrue(
				request
					.getFacetGroupNegation("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isEmpty()
			);
		}

		/**
		 * Verifies a relation declared at one level does not
		 * leak into the other one.
		 */
		@Test
		@DisplayName("keeps the two relation levels apart")
		void shouldKeepRelationLevelsApart() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsConjunction(
							"brand",
							WITH_DIFFERENT_GROUPS
						)
					)
				)
			);

			assertTrue(
				request
					.getFacetGroupConjunction("brand", WITH_DIFFERENT_GROUPS)
					.isPresent()
			);
			assertTrue(
				request
					.getFacetGroupConjunction("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isEmpty(),
				"a conjunction declared between groups must not decide the relation inside a group"
			);
		}

		/**
		 * Verifies both levels may be addressed at once.
		 */
		@Test
		@DisplayName("carries both levels of one reference")
		void shouldCarryBothLevelsOfOneReference() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsConjunction(
							"brand",
							WITH_DIFFERENT_FACETS_IN_GROUP,
							filterBy(entityPrimaryKeyInSet(1))
						),
						facetGroupsConjunction(
							"brand",
							WITH_DIFFERENT_GROUPS,
							filterBy(entityPrimaryKeyInSet(2))
						)
					)
				)
			);

			assertEquals(
				filterBy(entityPrimaryKeyInSet(1)),
				request.getFacetGroupConjunction("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.orElseThrow()
					.filterBy()
			);
			assertEquals(
				filterBy(entityPrimaryKeyInSet(2)),
				request.getFacetGroupConjunction("brand", WITH_DIFFERENT_GROUPS)
					.orElseThrow()
					.filterBy()
			);
		}

		/**
		 * Verifies two contradicting constraints at one
		 * level are refused.
		 */
		@Test
		@DisplayName("refuses two group filters at one level")
		void shouldRefuseTwoGroupFiltersAtOneLevel() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsConjunction(
							"brand",
							WITH_DIFFERENT_GROUPS,
							filterBy(entityPrimaryKeyInSet(1))
						),
						facetGroupsConjunction(
							"brand",
							WITH_DIFFERENT_GROUPS,
							filterBy(entityPrimaryKeyInSet(2))
						)
					)
				)
			);

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> request.getFacetGroupConjunction("brand", WITH_DIFFERENT_GROUPS)
			);
		}

		/**
		 * Verifies negation is honoured at either level - the
		 * single deliberate exception to the orthogonality of
		 * the two relation levels.
		 */
		@Test
		@DisplayName("returns negation declared at either level")
		void shouldReturnNegationDeclaredAtEitherLevel() {
			final EvitaRequest betweenGroups = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsNegation(
							"brand",
							WITH_DIFFERENT_GROUPS,
							filterBy(entityPrimaryKeyInSet(1))
						)
					)
				)
			);

			// by De Morgan's laws negating each facet and combining with AND is the same set as negating the
			// group's own disjunction, so the level the constraint states does not change the answer
			assertEquals(
				filterBy(entityPrimaryKeyInSet(1)),
				betweenGroups.getFacetGroupNegation("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.orElseThrow()
					.filterBy()
			);

			final EvitaRequest insideGroup = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsNegation(
							"brand",
							WITH_DIFFERENT_FACETS_IN_GROUP,
							filterBy(entityPrimaryKeyInSet(2))
						)
					)
				)
			);

			assertEquals(
				filterBy(entityPrimaryKeyInSet(2)),
				insideGroup.getFacetGroupNegation("brand", WITH_DIFFERENT_GROUPS)
					.orElseThrow()
					.filterBy()
			);
		}

		/**
		 * Verifies exclusivity declared at one level does not
		 * leak into the other one.
		 */
		@Test
		@DisplayName("keeps the two exclusivity levels apart")
		void shouldKeepExclusivityRelationLevelsApart() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsExclusivity(
							"brand",
							WITH_DIFFERENT_GROUPS
						)
					)
				)
			);

			assertTrue(
				request
					.getFacetGroupExclusivity("brand", WITH_DIFFERENT_GROUPS)
					.isPresent()
			);
			assertTrue(
				request
					.getFacetGroupExclusivity("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isEmpty(),
				"an exclusivity declared between groups must not decide the relation inside a group"
			);
		}

		/**
		 * Verifies the level a disjunction without an explicit
		 * one defaults to.
		 */
		@Test
		@DisplayName("a disjunction without a level is found between groups only")
		void shouldFindLevellessDisjunctionBetweenGroups() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						facetGroupsDisjunction(
							"brand",
							filterBy(entityPrimaryKeyInSet(1))
						)
					)
				)
			);

			// disjunction is already the system default inside a group, so this constraint has to point at the
			// other level to alter anything - the opposite default from every other `facetGroups*` constraint
			assertTrue(
				request
					.getFacetGroupDisjunction("brand", WITH_DIFFERENT_GROUPS)
					.isPresent()
			);
			assertTrue(
				request
					.getFacetGroupDisjunction("brand", WITH_DIFFERENT_FACETS_IN_GROUP)
					.isEmpty()
			);
		}
	}

	@Nested
	@DisplayName("Debug and telemetry")
	class DebugTest {

		/**
		 * Verifies telemetry not requested by default.
		 */
		@Test
		@DisplayName("telemetry not requested by default")
		void shouldNotRequestTelemetryByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(
				request.isQueryTelemetryRequested()
			);
		}

		/**
		 * Verifies telemetry requested when present.
		 */
		@Test
		@DisplayName("telemetry requested when present")
		void shouldRequestTelemetryWhenPresent() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(queryTelemetry())
				)
			);

			assertTrue(
				request.isQueryTelemetryRequested()
			);
		}

		/** Ordinary accessors record absence only in the presence flag. */
		@Test
		@DisplayName("Caches only the presence flag on the ordinary query path")
		@Tag(FULLTEXT)
		void shouldCacheOnlyPresenceWhenTelemetryIsAbsent() {
			final EvitaRequest request = createRequest(query(collection("product")));

			assertFalse(request.isQueryTelemetryRequested());
			assertFalse(request.isQueryTelemetryRankingRequested());
			assertNull(request.getQueryTelemetryExpandedTermsLimit());
			assertEquals(Boolean.FALSE, readField(request, "queryTelemetryRequested"));
			assertNull(readField(request, "queryTelemetryContainer"));
			assertEquals(Boolean.FALSE, readField(request, "queryTelemetryContainerExamined"));
		}

		/** The first plan check caches its absent container once the request knows telemetry is absent. */
		@Test
		@DisplayName("Caches an absent container when the plan check follows the presence check")
		void shouldCacheAbsenceWhenPlanCheckFollowsPresenceCheck() {
			final EvitaRequest request = createRequest(query(collection("product")));
			assertFalse(request.isQueryTelemetryRequested());
			assertEquals(Boolean.FALSE, readField(request, "queryTelemetryContainerExamined"));
			assertNull(readField(request, "queryTelemetryPlanRequested"));

			assertFalse(request.isQueryTelemetryPlanRequested());
			assertNull(readField(request, "queryTelemetryContainer"));
			assertEquals(Boolean.TRUE, readField(request, "queryTelemetryContainerExamined"));
		}

		/** The first presence check caches the actual container when one exists. */
		@Test
		@DisplayName("Caches the telemetry container when the query carries one")
		@Tag(FULLTEXT)
		void shouldCacheContainerWhenTelemetryIsPresent() {
			final QueryTelemetry telemetry = queryTelemetry(textRanking());
			final EvitaRequest request = createRequest(query(collection("product"), require(telemetry)));

			assertTrue(request.isQueryTelemetryRequested());
			assertSame(telemetry, readField(request, "queryTelemetryContainer"));
			assertEquals(Boolean.TRUE, readField(request, "queryTelemetryContainerExamined"));
			assertTrue(request.isQueryTelemetryRankingRequested());
		}

		/** A rebuilt query caches its own absence after the first ranking check uses the inherited presence flag. */
		@Test
		@DisplayName("Caches an absent container when a rebuilt query inherits the presence flag")
		@Tag(FULLTEXT)
		void shouldCacheAbsentContainerWhenDerivedRequestInheritsPresence() {
			final EvitaRequest request = createRequest(
				query(collection("product"), require(queryTelemetry(textRanking())))
			);
			assertTrue(request.isQueryTelemetryRequested());
			final EvitaRequest derived = request.deriveCopyWith("category", null, null, null, Set.of(Scope.LIVE));
			assertNull(readField(derived, "queryTelemetryContainer"));
			assertEquals(Boolean.FALSE, readField(derived, "queryTelemetryContainerExamined"));

			assertFalse(derived.isQueryTelemetryRankingRequested());
			assertTrue(derived.isQueryTelemetryRequested());
			assertNull(readField(derived, "queryTelemetryContainer"));
			assertEquals(Boolean.TRUE, readField(derived, "queryTelemetryContainerExamined"));
		}

		/** Queries without a direct text-matching part have no listing limit. */
		@Test
		@DisplayName("Omits the listing limit without a direct text-matching part")
		@Tag(FULLTEXT)
		void shouldReturnNoListingLimitWhenTextMatchingIsNotRequested() {
			final Query[] queries = {
				query(collection("product")),
				query(collection("product"), require(queryTelemetry())),
				query(collection("product"), require(queryTelemetry(plan()))),
				query(collection("product"), require(textMatching())),
				query(collection("product"), require(queryTelemetry(), textMatching()))
			};
			for (final Query query : queries) {
				final EvitaRequest request = createRequest(query);
				assertNull(request.getQueryTelemetryExpandedTermsLimit(), query::toString);
				// the second read answers from the cached absence
				assertNull(request.getQueryTelemetryExpandedTermsLimit(), query::toString);
			}
		}

		/** The text-matching part supplies a default, a positive limit or an explicit zero. */
		@Test
		@DisplayName("Returns the requested limit, including zero and the default")
		@Tag(FULLTEXT)
		void shouldReturnListingLimitWhenTextMatchingIsRequested() {
			assertEquals(20, createRequest(query(collection("product"), require(queryTelemetry(textMatching()))))
				.getQueryTelemetryExpandedTermsLimit());
			assertEquals(5, createRequest(query(collection("product"),
				require(queryTelemetry(textMatching(expandedTerms(5)))))).getQueryTelemetryExpandedTermsLimit());
			assertEquals(0, createRequest(query(collection("product"),
				require(queryTelemetry(plan(), textMatching(expandedTerms(0))))))
				.getQueryTelemetryExpandedTermsLimit());
		}

		/** A derived request rebuilds its query without telemetry even when the source has cached a limit. */
		@Test
		@DisplayName("Omits the cached limit when deriving a request that rebuilds the query")
		@Tag(FULLTEXT)
		void shouldReturnNoListingLimitWhenRequestIsDerived() {
			final EvitaRequest request = createRequest(query(collection("product"),
				require(queryTelemetry(textMatching(expandedTerms(5))))));
			assertEquals(5, request.getQueryTelemetryExpandedTermsLimit());
			final EvitaRequest derived = request.deriveCopyWith("category", null, null, null, Set.of(Scope.LIVE));
			assertNull(derived.getQueryTelemetryExpandedTermsLimit());
		}

		/** Adding an implicit locale leaves the original query and its limit intact. */
		@Test
		@DisplayName("Returns the same listing limit when the copy adds an implicit locale")
		@Tag(FULLTEXT)
		void shouldPreserveListingLimitWhenCopyAddsImplicitLocale() {
			final EvitaRequest request = createRequest(query(collection("product"),
				require(queryTelemetry(textMatching(expandedTerms(5))))));
			assertEquals(5, request.getQueryTelemetryExpandedTermsLimit());
			final EvitaRequest localized = new EvitaRequest(request, Locale.ENGLISH);
			assertEquals(5, localized.getQueryTelemetryExpandedTermsLimit());
		}

		/** Other telemetry parts and standalone ranking leave ranking capture off. */
		@Test
		@DisplayName("Leaves ranking off without a direct telemetry part")
		@Tag(FULLTEXT)
		void shouldKeepRankingOffWhenDirectPartIsAbsent() {
			final Query[] queries = {
				query(collection("product")),
				query(collection("product"), require(queryTelemetry())),
				query(collection("product"), require(queryTelemetry(plan()))),
				query(collection("product"), require(queryTelemetry(textMatching()))),
				query(collection("product"), require(textRanking())),
				query(collection("product"), require(queryTelemetry(), textRanking()))
			};
			for (final Query query : queries) {
				assertFalse(createRequest(query).isQueryTelemetryRankingRequested(), query::toString);
			}
		}

		/** Direct ranking survives alongside other parts in either order and through an implicit locale copy. */
		@Test
		@DisplayName("Enables ranking for a direct child and preserves it when adding a locale")
		@Tag(FULLTEXT)
		void shouldRequestRankingWhenPartIsDirect() {
			final Require[] requirements = {
				require(queryTelemetry(textRanking())),
				require(queryTelemetry(plan(), textMatching(expandedTerms(5)), textRanking())),
				require(queryTelemetry(textRanking(), textMatching(expandedTerms(5)), plan()))
			};
			for (final Require require : requirements) {
				final EvitaRequest request = createRequest(query(collection("product"), require));
				assertTrue(request.isQueryTelemetryRankingRequested(), require::toString);
				assertTrue(new EvitaRequest(request, Locale.ENGLISH).isQueryTelemetryRankingRequested(),
					require::toString);
			}
		}

		/** The shared container lookup gives every telemetry accessor the same answer whichever runs first. */
		@Test
		@DisplayName("Returns the same telemetry answers whichever accessor runs first")
		@Tag(FULLTEXT)
		void shouldReturnSameTelemetryAnswersWhicheverAccessorRunsFirst() {
			final Query query = query(collection("product"),
				require(queryTelemetry(plan(), textMatching(expandedTerms(5)), textRanking())));
			final EvitaRequest rankingFirst = createRequest(query);
			final EvitaRequest limitFirst = createRequest(query);
			final EvitaRequest planFirst = createRequest(query);

			assertTrue(rankingFirst.isQueryTelemetryRankingRequested());
			assertEquals(5, limitFirst.getQueryTelemetryExpandedTermsLimit());
			assertTrue(planFirst.isQueryTelemetryPlanRequested());

			final Map<String, EvitaRequest> requestsByFirstAccessor = Map.of(
				"ranking first", rankingFirst, "limit first", limitFirst, "plan first", planFirst
			);
			for (final Map.Entry<String, EvitaRequest> entry : requestsByFirstAccessor.entrySet()) {
				final EvitaRequest request = entry.getValue();
				assertTrue(request.isQueryTelemetryRequested(), entry.getKey());
				assertTrue(request.isQueryTelemetryPlanRequested(), entry.getKey());
				assertEquals(5, request.getQueryTelemetryExpandedTermsLimit(), entry.getKey());
				assertTrue(request.isQueryTelemetryRankingRequested(), entry.getKey());
			}
		}

		/** The accessor returns the signed keys in argument order, and a derived request does not inherit them. */
		@Test
		@Tag(FULLTEXT)
		void shouldReturnExplainedPrimaryKeysInArgumentOrder() {
			final QueryTelemetry telemetry = queryTelemetry(plan(), explainMissingPrimaryKeys(4, -2, 0, 4));
			final EvitaRequest request = createRequest(query(collection("product"), require(telemetry)));

			assertArrayEquals(new int[]{4, -2, 0, 4}, request.getQueryTelemetryExplainedPrimaryKeys());
			assertTrue(request.isQueryTelemetryPlanRequested());

			final EvitaRequest derived = request.deriveCopyWith("category", null, null, null, Set.of(Scope.LIVE));
			assertTrue(derived.isQueryTelemetryRequested());
			assertNull(derived.getQueryTelemetryExplainedPrimaryKeys());
		}

		/** A standalone part is accepted and leaves plain telemetry unchanged. */
		@Test
		@Tag(FULLTEXT)
		void shouldIgnoreExplainedPrimaryKeysWithoutDirectPlacement() {
			for (final Query query : List.of(
				query(collection("product")),
				query(collection("product"), require(queryTelemetry(plan()))),
				query(collection("product"), require(explainMissingPrimaryKeys(1), queryTelemetry()))
			)) {
				assertNull(createRequest(query).getQueryTelemetryExplainedPrimaryKeys());
			}
		}

		/** Without a resolved collection only a part naming keys is refused; a part naming none is accepted. */
		@Test
		@Tag(FULLTEXT)
		void shouldAcceptExplanationWithoutKeysWhenCollectionIsUnresolved() {
			final FilterBy filter = filterBy(entityPrimaryKeyInSet(1));
			final Query namingNone = query(filter, require(queryTelemetry(explainMissingPrimaryKeys())));
			final Query namingOne = query(filter, require(queryTelemetry(explainMissingPrimaryKeys(1))));

			final EvitaRequest request = createRequest(namingNone);

			assertArrayEquals(new int[0], request.getQueryTelemetryExplainedPrimaryKeys());
			assertThrows(EvitaInvalidUsageException.class, () -> createRequest(namingOne));
		}

		/** A rebuilt query retains the cached parent flags and evaluates its own request for either record. */
		@Test
		@DisplayName("Retains inherited telemetry flags and drops record parts when deriving a request")
		@Tag(FULLTEXT)
		void shouldKeepOnlyParentFlagsWhenRequestIsDerived() {
			final EvitaRequest request = createRequest(query(collection("product"),
				require(queryTelemetry(plan(), textMatching(expandedTerms(5)), textRanking()))));
			assertTrue(request.isQueryTelemetryRequested());
			assertTrue(request.isQueryTelemetryPlanRequested());
			assertEquals(5, request.getQueryTelemetryExpandedTermsLimit());
			assertTrue(request.isQueryTelemetryRankingRequested());

			final EvitaRequest derived = request.deriveCopyWith("category", null, null, null, Set.of(Scope.LIVE));
			assertTrue(derived.isQueryTelemetryRequested());
			assertTrue(derived.isQueryTelemetryPlanRequested());
			assertNull(derived.getQueryTelemetryExpandedTermsLimit());
			assertFalse(derived.isQueryTelemetryRankingRequested());
		}

		/**
		 * Verifies debug mode not enabled by default.
		 */
		@Test
		@DisplayName("debug mode not enabled by default")
		void shouldNotEnableDebugByDefault() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertFalse(
				request.isDebugModeEnabled(
					VERIFY_ALTERNATIVE_INDEX_RESULTS
				)
			);
		}

		/**
		 * Verifies debug mode enabled when specified.
		 */
		@Test
		@DisplayName("debug mode enabled when specified")
		void shouldEnableDebugWhenSpecified() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						debug(
							VERIFY_ALTERNATIVE_INDEX_RESULTS
						)
					)
				)
			);

			assertTrue(
				request.isDebugModeEnabled(
					VERIFY_ALTERNATIVE_INDEX_RESULTS
				)
			);
		}
	}

	@Nested
	@DisplayName("Scopes")
	class ScopeTest {

		/**
		 * Verifies default scope is LIVE.
		 */
		@Test
		@DisplayName("defaults to LIVE scope")
		void shouldDefaultToLiveScope() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			final Set<Scope> scopes = request.getScopes();
			assertEquals(1, scopes.size());
			assertTrue(scopes.contains(Scope.LIVE));
		}

		/**
		 * Verifies explicit scope from filter.
		 */
		@Test
		@DisplayName("returns explicit scope from filter")
		void shouldReturnExplicitScope() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						scope(Scope.ARCHIVED)
					)
				)
			);

			final Set<Scope> scopes = request.getScopes();
			assertTrue(scopes.contains(Scope.ARCHIVED));
		}

		/**
		 * Verifies that the array keeps the order `scope(...)` listed the scopes in - first-match lookups walk it and
		 * prefer the earlier scope - while the set only answers membership.
		 */
		@Test
		@DisplayName("keeps the requested scope order in the array")
		void shouldKeepTheRequestedScopeOrderInTheArray() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						scope(Scope.ARCHIVED, Scope.LIVE)
					)
				)
			);

			assertArrayEquals(new Scope[]{Scope.ARCHIVED, Scope.LIVE}, request.getScopesAsArray());
			assertEquals(EnumSet.of(Scope.LIVE, Scope.ARCHIVED), request.getScopes());
		}

		/**
		 * Verifies that a derived request keeps the order of the scopes it was handed.
		 */
		@Test
		@DisplayName("keeps the scope order in a derived request")
		void shouldKeepTheScopeOrderInADerivedRequest() {
			final EvitaRequest request = createRequest(
				query(collection("a"))
			);
			final Set<Scope> archivedFirst = new LinkedHashSet<>(List.of(Scope.ARCHIVED, Scope.LIVE));

			final EvitaRequest copy = request.deriveCopyWith("b", null, null, null, archivedFirst);

			assertArrayEquals(new Scope[]{Scope.ARCHIVED, Scope.LIVE}, copy.getScopesAsArray());
			assertArrayEquals(
				new Scope[]{Scope.ARCHIVED, Scope.LIVE},
				Objects.requireNonNull(QueryUtils.findFilter(copy.getQuery(), EntityScope.class))
					.getScopesInRequestedOrder()
			);
		}

		/**
		 * Verifies that a derived request given a filter with its own `scope(...)` keeps the order that constraint
		 * lists the scopes in - the copy takes its scopes from the passed filter rather than from the source request,
		 * and a unique lookup in the derived query prefers the scope listed first.
		 */
		@Test
		@DisplayName("keeps the requested scope order of a scope in the filter a derived request is given")
		void shouldKeepTheRequestedScopeOrderOfAScopeInTheDerivedFilter() {
			final EvitaRequest request = createRequest(
				query(collection("a"))
			);

			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(scope(Scope.ARCHIVED, Scope.LIVE)), null, entityFetch()
			);

			assertArrayEquals(new Scope[]{Scope.ARCHIVED, Scope.LIVE}, copy.getScopesAsArray());
			assertEquals(EnumSet.of(Scope.LIVE, Scope.ARCHIVED), copy.getScopes());
		}

		/**
		 * Verifies that a `scope(...)` nested in `referenceHaving` targets the referenced entities only - with no
		 * `scope(...)` of its own the query keeps the default scopes.
		 */
		@Test
		@DisplayName("ignores a scope nested in referenceHaving when the query has none of its own")
		void shouldIgnoreAScopeNestedInASeparateContainerWhenNoOuterScopeExists() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						referenceHaving("brand", entityHaving(scope(Scope.ARCHIVED)))
					)
				)
			);

			assertArrayEquals(Scope.DEFAULT_SCOPES, request.getScopesAsArray());
			assertEquals(EnumSet.of(Scope.LIVE), request.getScopes());
		}

		/**
		 * Verifies that the query's own `scope(...)` is taken, in its requested order, when another `scope(...)` is
		 * nested in `referenceHaving` - the nested one neither replaces it nor collides with it.
		 */
		@Test
		@DisplayName("takes the outer scope when another one is nested in referenceHaving")
		void shouldTakeTheOuterScopeWhenAnotherIsNestedInASeparateContainer() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						scope(Scope.ARCHIVED, Scope.LIVE),
						referenceHaving("brand", entityHaving(scope(Scope.LIVE)))
					)
				)
			);

			assertArrayEquals(new Scope[]{Scope.ARCHIVED, Scope.LIVE}, request.getScopesAsArray());
			assertEquals(EnumSet.of(Scope.LIVE, Scope.ARCHIVED), request.getScopes());
		}

		/**
		 * Verifies scopesAsArray matches getScopes.
		 */
		@Test
		@DisplayName("scopesAsArray matches getScopes")
		void shouldMatchScopesAsArray() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			final Scope[] arr = request.getScopesAsArray();
			final Set<Scope> set = request.getScopes();

			assertEquals(set.size(), arr.length);
			for (final Scope s : arr) {
				assertTrue(set.contains(s));
			}
		}
	}

	/** Requested filter scopes survive narrowed searches and reset with an explicit new filter scope. */
	@Nested
	@DisplayName("Scopes admitted by derived filters")
	class RequestedScopesTest {
		/**
		 * The owner searches the live scope and admits both. An explicit live pair narrows its admission as well, and
		 * the derived request still carries the content it fetches.
		 */
		@Test
		@DisplayName("Narrow both sets to an explicit scope pair when deriving fetched content")
		void shouldNarrowSearchedAndAdmittedScopesWhenExplicitPairIsNarrow() {
			final EvitaRequest root = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest owner = root.deriveCopyWith("b", null, null, null, Set.of(Scope.LIVE));

			final EvitaRequest copy = owner.deriveCopyWithScopes("c", new FilterBy(), null,
				entityFetch(attributeContent("code"), attributeContent("label")),
				Set.of(Scope.LIVE), Set.of(Scope.LIVE));

			assertEquals(Set.of(Scope.LIVE), copy.getScopes());
			assertEquals(Set.of(Scope.LIVE), copy.getRequestedScopes());
			assertEquals(Set.of("code", "label"), copy.getEntityAttributeSet());
		}

		/** An explicit pair searching the archived scope admits both, independently of what the owner searches. */
		@Test
		@DisplayName("Keep an admitted set wider than the searched one when deriving fetched content")
		void shouldKeepWiderAdmittedScopesWhenExplicitPairDiffers() {
			final EvitaRequest root = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest owner = root.deriveCopyWith("b", null, null, null, Set.of(Scope.LIVE));

			final EvitaRequest copy = owner.deriveCopyWithScopes("c", new FilterBy(), null, entityFetch(),
				Set.of(Scope.ARCHIVED), Set.of(Scope.values()));

			assertEquals(Set.of(Scope.ARCHIVED), copy.getScopes());
			assertEquals(Set.of(Scope.values()), copy.getRequestedScopes());
		}

		/** A further derivation whose filter names no scope inherits the explicit pair of its source. */
		@Test
		@DisplayName("Inherit the explicit scope pair when deriving without scopes")
		void shouldInheritExplicitPairWhenDerivingWithoutScopes() {
			final EvitaRequest root = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest owner = root.deriveCopyWith("b", null, null, null, Set.of(Scope.LIVE));
			final EvitaRequest source = owner.deriveCopyWithScopes("c", new FilterBy(), null, entityFetch(),
				Set.of(Scope.ARCHIVED), Set.of(Scope.values()));

			final EvitaRequest copy = source.deriveCopyWith("d", new FilterBy(), null, entityFetch());

			assertEquals(Set.of(Scope.ARCHIVED), copy.getScopes());
			assertEquals(Set.of(Scope.values()), copy.getRequestedScopes());
		}

		/** A root request admits precisely the scopes it searches. */
		@Test
		@DisplayName("Root request admits its searched scopes")
		void shouldUseSearchedScopesWhenRequestIsRoot() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			assertSame(request.getScopes(), request.getRequestedScopes());
		}

		/** Five-argument derivation widens admission without widening the search. */
		@Test
		@DisplayName("Derivation unites inherited and searched scopes")
		void shouldUniteRequestedScopesWhenDerivedSearchWidens() {
			final EvitaRequest request = createRequest(query(collection("a")));
			final EvitaRequest copy = request.deriveCopyWith("b", null, null, null, EnumSet.of(Scope.ARCHIVED));
			assertEquals(EnumSet.of(Scope.ARCHIVED), copy.getScopes());
			assertEquals(EnumSet.allOf(Scope.class), copy.getRequestedScopes());
			final EvitaRequest narrowed = copy.deriveCopyWith("c", null, null, null, EnumSet.of(Scope.LIVE));
			assertSame(copy.getRequestedScopes(), narrowed.getRequestedScopes());
		}

		/** The explicit overload accepts the caller's admission set independently of its search. */
		@Test
		@DisplayName("Explicit derivation uses exactly the supplied admission set")
		void shouldUseSuppliedRequestedScopesWhenExplicitlyDerived() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final Set<Scope> requested = EnumSet.of(Scope.LIVE);
			final EvitaRequest copy = request.deriveCopyWith(
				"b", null, null, null, EnumSet.of(Scope.ARCHIVED), requested
			);
			assertEquals(EnumSet.of(Scope.ARCHIVED), copy.getScopes());
			assertSame(requested, copy.getRequestedScopes());
		}

		/** A chain must retain the widest inherited admission set, including plain locale and requirement copies. */
		@Test
		@DisplayName("Chained searches, locale and requirement copies retain the widest admission set")
		void shouldKeepWidestRequestedScopesWhenCopiesAreChained() {
			final EvitaRequest root = createRequest(query(collection("a")));
			final EvitaRequest wide = root.deriveCopyWith("b", null, null, null, EnumSet.of(Scope.ARCHIVED));
			final EvitaRequest narrow = wide.deriveCopyWith("c", null, null, null, EnumSet.of(Scope.LIVE));
			final EvitaRequest localeCopy = new EvitaRequest(narrow, Locale.ENGLISH);
			final EvitaRequest requirementCopy = localeCopy.deriveCopyWith("d", entityFetch());
			assertEquals(EnumSet.allOf(Scope.class), requirementCopy.getRequestedScopes());
			assertEquals(EnumSet.of(Scope.LIVE), requirementCopy.getScopes());
			final EvitaRequest inherited = requirementCopy.deriveCopyWith(
				"e", filterBy(attributeEquals("x", 1)), null, entityFetch()
			);
			assertEquals(EnumSet.allOf(Scope.class), inherited.getRequestedScopes());
			assertEquals(EnumSet.of(Scope.LIVE), inherited.getScopes());
		}

		/** The own scope of the filter does not narrow admission: a caller honouring it passes it explicitly. */
		@Test
		@DisplayName("Derivation admits inherited and searched scopes although the filter names a narrower scope")
		void shouldUniteRequestedScopesWhenDerivedFilterNamesNarrowerScope() {
			final EvitaRequest root = createRequest(query(collection("a")));

			final EvitaRequest copy = root.deriveCopyWith(
				"b", filterBy(scope(Scope.LIVE), attributeEquals("x", 1)), null, null, EnumSet.of(Scope.ARCHIVED)
			);

			assertEquals(EnumSet.allOf(Scope.class), copy.getRequestedScopes());
			assertEquals(EnumSet.of(Scope.ARCHIVED), copy.getScopes());
		}

		/** The own scope of the filter does not widen admission either. */
		@Test
		@DisplayName("Derivation does not admit a scope only the filter names")
		void shouldNotAdmitScopeWhenOnlyDerivedFilterNamesIt() {
			final EvitaRequest root = createRequest(query(collection("a")));

			final EvitaRequest copy = root.deriveCopyWith(
				"b", filterBy(scope(Scope.ARCHIVED), attributeEquals("x", 1)), null, null, EnumSet.of(Scope.LIVE)
			);

			assertEquals(EnumSet.of(Scope.LIVE), copy.getRequestedScopes());
		}

		/** A new scope at the filter's own level replaces inherited admission in the four-argument overload. */
		@Test
		@DisplayName("An explicit filter scope replaces inherited admission")
		void shouldResetRequestedScopesWhenDerivedFilterNamesScope() {
			final EvitaRequest root = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest narrow = root.deriveCopyWith("b", null, null, null, EnumSet.of(Scope.ARCHIVED));
			final EvitaRequest copy = narrow.deriveCopyWith(
				"c", filterBy(scope(Scope.LIVE)), null, entityFetch()
			);
			assertEquals(EnumSet.of(Scope.LIVE), copy.getScopes());
			assertSame(copy.getScopes(), copy.getRequestedScopes());
		}
	}

	@Nested
	@DisplayName("Copy derivation with scope enforcement")
	class DeriveCopyWithScopeTest {

		/** The sole foreign container stays beside the new root scope. */
		@Test
		@DisplayName("Enforce one archived scope when a foreign container is the sole child")
		void shouldPreserveFilterWhenSoleForeignChildIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(inScope(Scope.LIVE, attributeEquals("x", 1))),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED), inScope(Scope.LIVE, attributeEquals("x", 1))),
				copy.getQuery().getFilterBy());
		}

		/** A primary-key sibling and a foreign container both survive scope enforcement. */
		@Test
		@DisplayName("Enforce one archived scope when a foreign container is beside a primary key")
		void shouldPreserveFilterWhenForeignChildBesidePrimaryKeyIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(entityPrimaryKeyInSet(1), inScope(Scope.LIVE, attributeEquals("x", 1))),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED), entityPrimaryKeyInSet(1),
				inScope(Scope.LIVE, attributeEquals("x", 1))),
				copy.getQuery().getFilterBy());
		}

		/** A conjunction retains both its foreign container and its attribute sibling. */
		@Test
		@DisplayName("Enforce one archived scope when a foreign container is inside a conjunction")
		void shouldPreserveFilterWhenForeignChildInsideAndIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(and(inScope(Scope.LIVE, attributeEquals("x", 1)), attributeEquals("y", 1))),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED),
				and(inScope(Scope.LIVE, attributeEquals("x", 1)), attributeEquals("y", 1))),
				copy.getQuery().getFilterBy());
		}

		/** The filter's existing scope is replaced exactly once. */
		@Test
		@DisplayName("Enforce one archived scope when the filter names its own scope")
		void shouldPreserveFilterWhenExistingScopeIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(scope(Scope.LIVE), attributeEquals("x", 1)),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED), attributeEquals("x", 1)),
				copy.getQuery().getFilterBy());
		}

		/** An entity level's own scope remains below the enforced root scope. */
		@Test
		@DisplayName("Enforce one archived scope when a nested entity names a scope")
		void shouldPreserveFilterWhenNestedScopeIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(entityHaving(and(scope(Scope.LIVE), inScope(Scope.LIVE, attributeEquals("x", 1))))),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED),
				entityHaving(and(scope(Scope.LIVE), inScope(Scope.LIVE, attributeEquals("x", 1))))),
				copy.getQuery().getFilterBy());
		}

		/** An inherited foreign container survives below a separate entity level. */
		@Test
		@DisplayName("Enforce one archived scope when a nested entity inherits requested scopes")
		void shouldPreserveFilterWhenNestedForeignContainerIsCopied() {
			final EvitaRequest request = createRequest(query(collection("a"), filterBy(scope(Scope.values()))));
			final EvitaRequest copy = request.deriveCopyWith(
				"b", filterBy(entityHaving(inScope(Scope.LIVE, attributeEquals("x", 1)))),
				null, null, EnumSet.of(Scope.ARCHIVED)
			);
			assertEquals(filterBy(scope(Scope.ARCHIVED), entityHaving(inScope(Scope.LIVE, attributeEquals("x", 1)))),
				copy.getQuery().getFilterBy());
		}

		/**
		 * Verifies scope added to request without filter.
		 */
		@Test
		@DisplayName("adds scope without filter")
		void shouldAddScopeToRequestWithoutFilter() {
			final EvitaRequest request = createRequest(
				query(collection("a"))
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"b", null, null,
					Locale.ENGLISH,
					EnumSet.of(Scope.ARCHIVED)
				);

			assertEquals("b", copy.getEntityType());
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
			assertEquals(
				EnumSet.of(Scope.ARCHIVED),
				copy.getScopes()
			);
			assertEquals(
				"""
					query(
						collection('b'),
						filterBy(
							scope(ARCHIVED)
						)
					)""",
				copy.getQuery().prettyPrint()
			);
		}

		/**
		 * Verifies scope added replacing existing filter.
		 */
		@Test
		@DisplayName("adds scope replacing filter")
		void shouldAddScopeToRequest() {
			final EvitaRequest request = createRequest(
				query(
					collection("a"),
					filterBy(
						entityLocaleEquals(Locale.GERMAN)
					)
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"b", null, null,
					Locale.ENGLISH,
					EnumSet.of(Scope.ARCHIVED)
				);

			assertEquals("b", copy.getEntityType());
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
			assertEquals(
				EnumSet.of(Scope.ARCHIVED),
				copy.getScopes()
			);
			assertEquals(
				"""
					query(
						collection('b'),
						filterBy(
							scope(ARCHIVED)
						)
					)""",
				copy.getQuery().prettyPrint()
			);
		}

		/**
		 * Verifies scope replacement in existing filter.
		 */
		@Test
		@DisplayName("replaces existing scope")
		void shouldReplaceScopeInRequest() {
			final EvitaRequest request = createRequest(
				query(
					collection("a"),
					filterBy(scope(Scope.LIVE))
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"b", null, null,
					Locale.ENGLISH,
					EnumSet.of(Scope.ARCHIVED)
				);

			assertEquals("b", copy.getEntityType());
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
			assertEquals(
				EnumSet.of(Scope.ARCHIVED),
				copy.getScopes()
			);
			assertEquals(
				"""
					query(
						collection('b'),
						filterBy(
							scope(ARCHIVED)
						)
					)""",
				copy.getQuery().prettyPrint()
			);
		}

		/**
		 * Verifies scope replacement excludes non-matching
		 * inScope containers.
		 */
		@Test
		@DisplayName("excludes non-matching containers")
		void shouldExcludeNonMatchingContainers() {
			final EvitaRequest request = createRequest(
				query(
					collection("a"),
					filterBy(
						inScope(
							Scope.LIVE,
							attributeIs(
								"code", NOT_NULL
							)
						),
						scope(
							Scope.LIVE,
							Scope.ARCHIVED
						)
					)
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"b", null, null,
					Locale.ENGLISH,
					EnumSet.of(Scope.ARCHIVED)
				);

			assertEquals("b", copy.getEntityType());
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
			assertEquals(
				EnumSet.of(Scope.ARCHIVED),
				copy.getScopes()
			);
			assertEquals(
				"""
					query(
						collection('b'),
						filterBy(
							scope(ARCHIVED)
						)
					)""",
				copy.getQuery().prettyPrint()
			);
		}
	}

	@Nested
	@DisplayName(
		"Copy derivation with entity requirements"
	)
	class DeriveCopyWithRequirementsTest {

		/**
		 * Verifies deriveCopyWith entity requirements
		 * overrides entity type.
		 */
		@Test
		@DisplayName("overrides entity type")
		void shouldOverrideEntityType() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch())
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"brand",
					entityFetch(attributeContent())
				);

			assertEquals("brand", copy.getEntityType());
			assertTrue(copy.isRequiresEntity());
		}

		/**
		 * Verifies deriveCopyWith null entity type.
		 */
		@Test
		@DisplayName("allows null entity type")
		void shouldAllowNullEntityType() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch())
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					null,
					entityFetch()
				);

			assertNull(copy.getEntityType());
		}

		/**
		 * Verifies 4-param deriveCopyWith with filterBy.
		 */
		@Test
		@DisplayName("overrides with filter and order")
		void shouldOverrideWithFilterAndOrder() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch())
				)
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"brand",
					filterBy(
						entityLocaleEquals(
							Locale.ENGLISH
						)
					),
					null,
					entityFetch()
				);

			assertEquals("brand", copy.getEntityType());
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
		}

		/**
		 * Verifies alignedNow is preserved in copy.
		 */
		@Test
		@DisplayName("preserves alignedNow")
		void shouldPreserveAlignedNow() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"brand",
					entityFetch()
				);

			assertEquals(
				request.getAlignedNow(),
				copy.getAlignedNow()
			);
		}

		/**
		 * Verifies facet group exclusivity travels into the
		 * derived request just as the other three relations do.
		 */
		@Test
		@DisplayName("propagates facet group exclusivity")
		void shouldPropagateFacetGroupExclusivityToDerivedRequest() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(
						entityFetch(),
						facetGroupsExclusivity(
							"brand",
							WITH_DIFFERENT_GROUPS,
							filterBy(entityPrimaryKeyInSet(1))
						)
					)
				)
			);

			// the derived query carries only the entity fetch, so the settings can reach the copy through the
			// memoized field alone - reading it here is what fills that field in on the parent
			assertTrue(
				request.getFacetGroupExclusivity("brand", WITH_DIFFERENT_GROUPS).isPresent()
			);

			final EvitaRequest copy =
				request.deriveCopyWith(
					"brand",
					entityFetch()
				);

			assertEquals(
				filterBy(entityPrimaryKeyInSet(1)),
				copy.getFacetGroupExclusivity("brand", WITH_DIFFERENT_GROUPS)
					.orElseThrow()
					.filterBy()
			);
		}
	}

	@Nested
	@DisplayName("Implicit locale constructor")
	class ImplicitLocaleConstructorTest {

		/**
		 * Verifies implicit locale copy constructor.
		 */
		@Test
		@DisplayName("sets implicit locale")
		void shouldSetImplicitLocale() {
			final EvitaRequest original = createRequest(
				query(collection("product"))
			);

			final EvitaRequest copy = new EvitaRequest(
				original, Locale.KOREAN
			);

			assertEquals(
				Locale.KOREAN, copy.getImplicitLocale()
			);
			// original query preserved
			assertSame(
				original.getQuery(), copy.getQuery()
			);
		}

		/**
		 * Verifies memoized values are shared in copy.
		 */
		@Test
		@DisplayName("shares memoized values")
		void shouldShareMemoizedValues() {
			final EvitaRequest original = createRequest(
				query(
					collection("product"),
					filterBy(
						entityLocaleEquals(
							Locale.ENGLISH
						)
					)
				)
			);
			// force memoization
			original.getLocale();

			final EvitaRequest copy = new EvitaRequest(
				original, Locale.GERMAN
			);

			// explicit locale should be preserved from
			// original memoized value
			assertEquals(
				Locale.ENGLISH, copy.getLocale()
			);
		}
	}

	@Nested
	@DisplayName("Hierarchy")
	class HierarchyTest {

		/**
		 * Verifies null hierarchy when not in query.
		 */
		@Test
		@DisplayName(
			"returns null when no hierarchy filter"
		)
		void shouldReturnNullWhenNoHierarchy() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			assertNull(
				request.getHierarchyWithin(null)
			);
		}

		/**
		 * Verifies hierarchy with reference name.
		 */
		@Test
		@DisplayName("returns hierarchy for reference")
		void shouldReturnHierarchyForReference() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						hierarchyWithin(
							"category",
							entityPrimaryKeyInSet(5)
						)
					)
				)
			);

			assertNotNull(
				request.getHierarchyWithin("category")
			);
		}

		/**
		 * Verifies null hierarchy for wrong reference.
		 */
		@Test
		@DisplayName(
			"returns null for wrong reference name"
		)
		void shouldReturnNullForWrongRef() {
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					filterBy(
						hierarchyWithin(
							"category",
							entityPrimaryKeyInSet(5)
						)
					)
				)
			);

			assertNull(
				request.getHierarchyWithin("brand")
			);
		}
	}

	@Nested
	@DisplayName("Duplicate content requirements")
	@Tag(REQUIRE)
	@Tag(REFERENCE)
	class DuplicateContentRequirementTest {

		/**
		 * Builds a request fetching the passed content requirements
		 * from the `product` collection.
		 */
		@Nonnull
		private static EvitaRequest createFetchRequest(
			@Nonnull EntityContentRequire... requirements
		) {
			return createRequest(
				query(
					collection("product"),
					require(entityFetch(requirements))
				)
			);
		}

		/**
		 * Returns the single {@link AttributeContent} requirement held
		 * directly by the passed fetch container.
		 */
		@Nonnull
		private static AttributeContent attributeContentOf(
			@Nonnull EntityFetch entityFetch
		) {
			AttributeContent found = null;
			for (final EntityContentRequire requirement :
				entityFetch.getRequirements()) {
				if (requirement instanceof AttributeContent attributeContent) {
					assertNull(
						found,
						"More than one attributeContent in " + entityFetch
					);
					found = attributeContent;
				}
			}
			assertNotNull(
				found, "No attributeContent in " + entityFetch
			);
			return found;
		}

		/**
		 * Builds a `referenceContent` carrying an instance name
		 * (alias), the shape produced by the GraphQL API.
		 */
		@Nonnull
		private static ReferenceContent namedReferenceContent(
			@Nonnull String instanceName,
			@Nonnull String referenceName,
			@Nonnull EntityFetch entityRequirement
		) {
			return new ReferenceContent(
				instanceName,
				ManagedReferencesBehaviour.ANY,
				new String[]{referenceName},
				new RequireConstraint[]{entityRequirement},
				new Constraint<?>[0]
			);
		}

		/**
		 * Returns a `referenceContent` naming several references and
		 * filtering all of them - a shape the fluent factories do not
		 * offer, because a filter is only meaningful for one
		 * reference at a time.
		 */
		@Nonnull
		private static ReferenceContent filteredReferenceContent(
			@Nonnull FilterBy filterBy,
			@Nonnull String... referenceNames
		) {
			return new ReferenceContent(
				null,
				ManagedReferencesBehaviour.ANY,
				referenceNames,
				new RequireConstraint[0],
				new Constraint<?>[]{filterBy}
			);
		}

		/**
		 * Verifies two reference contents for one reference are
		 * merged into a single requirement with both bodies.
		 */
		@Test
		@DisplayName("merges two referenceContent of one reference")
		void shouldMergeTwoReferenceContentsOfSameReference() {
			final EvitaRequest request = createFetchRequest(
				referenceContent(
					"category",
					entityFetch(attributeContent("code"))
				),
				referenceContent(
					"category",
					entityFetch(attributeContent("name"))
				)
			);

			final Map<String, RequirementContext> referenceFetch =
				request.getReferenceEntityFetch();
			assertEquals(1, referenceFetch.size());
			final RequirementContext categoryContext =
				referenceFetch.get("category");
			assertNotNull(categoryContext);
			final EntityFetch categoryFetch =
				categoryContext.entityFetch();
			assertNotNull(categoryFetch);
			assertEquals(
				Set.of("code", "name"),
				attributeContentOf(categoryFetch)
					.getAttributeNamesAsSet()
			);
			assertNull(
				request.getDefaultReferenceRequirement()
			);
		}

		/**
		 * Verifies two default reference contents collapse into a
		 * single default requirement.
		 */
		@Test
		@DisplayName("merges two referenceContentAll")
		void shouldMergeTwoDefaultReferenceContents() {
			final EvitaRequest request = createFetchRequest(
				referenceContentAll(),
				referenceContentAll()
			);

			assertNotNull(
				request.getDefaultReferenceRequirement()
			);
			assertTrue(
				request.getReferenceEntityFetch().isEmpty()
			);
			assertTrue(
				request.isRequiresEntityReferences()
			);
		}

		/**
		 * Verifies a default reference content and a reference
		 * specific one stay two independent requirements.
		 */
		@Test
		@DisplayName("keeps default beside name specific")
		void shouldKeepDefaultBesideNameSpecific() {
			final EvitaRequest request = createFetchRequest(
				referenceContentAll(),
				referenceContent(
					"category",
					entityFetch(attributeContent("code"))
				)
			);

			assertNotNull(
				request.getDefaultReferenceRequirement()
			);
			final Map<String, RequirementContext> referenceFetch =
				request.getReferenceEntityFetch();
			assertEquals(1, referenceFetch.size());
			final RequirementContext categoryContext =
				referenceFetch.get("category");
			assertNotNull(categoryContext);
			final EntityFetch categoryFetch =
				categoryContext.entityFetch();
			assertNotNull(categoryFetch);
			assertEquals(
				Set.of("code"),
				attributeContentOf(categoryFetch)
					.getAttributeNamesAsSet()
			);
		}

		/**
		 * Verifies two occurrences of one reference content alias
		 * merge into a single named requirement.
		 */
		@Test
		@DisplayName("merges two occurrences of one alias")
		void shouldMergeTwoOccurrencesOfOneAlias() {
			final EvitaRequest request = createFetchRequest(
				namedReferenceContent(
					"alias", "category",
					entityFetch(attributeContent("code"))
				),
				namedReferenceContent(
					"alias", "category",
					entityFetch(attributeContent("name"))
				)
			);

			final Map<ReferenceContentKey, RequirementContext> namedFetch =
				request.getNamedReferenceEntityFetch();
			assertEquals(1, namedFetch.size());
			final RequirementContext aliasContext = namedFetch.get(
				new ReferenceContentKey("alias", "category")
			);
			assertNotNull(aliasContext);
			final EntityFetch aliasFetch = aliasContext.entityFetch();
			assertNotNull(aliasFetch);
			assertEquals(
				Set.of("code", "name"),
				attributeContentOf(aliasFetch)
					.getAttributeNamesAsSet()
			);
		}

		/**
		 * Verifies two distinct aliases of one reference stay two
		 * independent named requirements.
		 */
		@Test
		@DisplayName("keeps two distinct aliases apart")
		void shouldKeepTwoDistinctAliasesApart() {
			final EvitaRequest request = createFetchRequest(
				namedReferenceContent(
					"first", "category",
					entityFetch(attributeContent("code"))
				),
				namedReferenceContent(
					"second", "category",
					entityFetch(attributeContent("name"))
				)
			);

			final Map<ReferenceContentKey, RequirementContext> namedFetch =
				request.getNamedReferenceEntityFetch();
			assertEquals(2, namedFetch.size());
			assertNotNull(
				namedFetch.get(
					new ReferenceContentKey("first", "category")
				)
			);
			assertNotNull(
				namedFetch.get(
					new ReferenceContentKey("second", "category")
				)
			);
		}

		/**
		 * Verifies two attribute contents merge and that the "all"
		 * variant absorbs the specific one.
		 */
		@Test
		@DisplayName("merges attributeContent with all variant")
		void shouldMergeAttributeContentWithAllVariant() {
			final EvitaRequest request = createFetchRequest(
				entityFetchAllContentAnd(
					attributeContent("code")
				)
			);

			assertTrue(
				request.isRequiresEntityAttributes()
			);
			assertTrue(
				request.getEntityAttributeSet().isEmpty()
			);
		}

		/**
		 * Verifies two associated data contents merge and that the
		 * "all" variant absorbs the specific one.
		 */
		@Test
		@DisplayName("merges associatedDataContent with all variant")
		void shouldMergeAssociatedDataContentWithAllVariant() {
			final EvitaRequest request = createFetchRequest(
				associatedDataContent("labels"),
				associatedDataContentAll()
			);

			assertTrue(
				request.isRequiresEntityAssociatedData()
			);
			assertTrue(
				request.getEntityAssociatedDataSet().isEmpty()
			);
		}

		/**
		 * Verifies two price contents merge into the richer fetch
		 * mode while keeping the union of additional price lists.
		 */
		@Test
		@DisplayName("merges priceContent into richer mode")
		@Tag(PRICE)
		void shouldMergePriceContentIntoRicherMode() {
			final EvitaRequest request = createFetchRequest(
				priceContent(
					RESPECTING_FILTER, "basic"
				),
				priceContentAll()
			);

			assertEquals(
				ALL, request.getRequiresEntityPrices()
			);
			assertArrayEquals(
				new String[]{"basic"},
				request.getFetchesAdditionalPriceLists()
			);
		}

		/**
		 * Verifies two identical accompanying price requirements
		 * collapse into a single calculated price.
		 */
		@Test
		@DisplayName("merges two identical accompanyingPriceContent")
		@Tag(PRICE)
		void shouldMergeTwoIdenticalAccompanyingPriceContents() {
			final EvitaRequest request = createFetchRequest(
				priceContentAll(),
				accompanyingPriceContent(
					"reference", "a", "b"
				),
				accompanyingPriceContent(
					"reference", "a", "b"
				)
			);

			final AccompanyingPrice[] accompanyingPrices =
				request.getAccompanyingPrices();
			assertEquals(1, accompanyingPrices.length);
			assertEquals(
				"reference",
				accompanyingPrices[0].priceName()
			);
			assertArrayEquals(
				new String[]{"a", "b"},
				accompanyingPrices[0].priceListPriority()
			);
		}

		/**
		 * Verifies two differently named accompanying price
		 * requirements both survive the reduction.
		 */
		@Test
		@DisplayName("keeps two named accompanyingPriceContent apart")
		@Tag(PRICE)
		void shouldKeepTwoNamedAccompanyingPriceContentsApart() {
			final EvitaRequest request = createFetchRequest(
				priceContentAll(),
				accompanyingPriceContent("first", "a"),
				accompanyingPriceContent("second", "b")
			);

			final AccompanyingPrice[] accompanyingPrices =
				request.getAccompanyingPrices();
			assertEquals(2, accompanyingPrices.length);
			final Set<String> priceNames = new HashSet<>();
			for (final AccompanyingPrice price : accompanyingPrices) {
				priceNames.add(price.priceName());
			}
			assertEquals(
				Set.of("first", "second"), priceNames
			);
		}

		/**
		 * Verifies one accompanying price requested from two
		 * different price list sequences is refused.
		 */
		@Test
		@DisplayName("refuses conflicting accompanying price lists")
		@Tag(PRICE)
		void shouldRefuseConflictingAccompanyingPriceLists() {
			final EvitaRequest request = createFetchRequest(
				priceContentAll(),
				accompanyingPriceContent(
					"reference", "a"
				),
				accompanyingPriceContent(
					"reference", "b"
				)
			);

			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				request::getAccompanyingPrices
			);
			assertTrue(
				exception.getMessage().contains("reference"),
				exception.getMessage()
			);
		}

		/**
		 * Verifies two data in locales requirements merge and that
		 * the "all" variant absorbs the specific one.
		 */
		@Test
		@DisplayName("merges dataInLocales with all variant")
		void shouldMergeDataInLocalesWithAllVariant() {
			final EvitaRequest request = createFetchRequest(
				dataInLocales(Locale.GERMAN),
				dataInLocalesAll()
			);

			final Set<Locale> requiredLocales =
				request.getRequiredLocales();
			assertNotNull(requiredLocales);
			// empty set means all locales - see DataInLocales
			assertTrue(requiredLocales.isEmpty());
		}

		/**
		 * Verifies two hierarchy contents merge instead of making
		 * the parent lookup fail.
		 */
		@Test
		@DisplayName("merges two hierarchyContent")
		@Tag(HIERARCHY)
		void shouldMergeTwoHierarchyContents() {
			final EvitaRequest request = createFetchRequest(
				hierarchyContent(),
				hierarchyContent()
			);

			assertTrue(request.isRequiresParent());
			assertNotNull(request.getHierarchyContent());
		}

		/**
		 * Verifies two reference contents of one reference that
		 * disagree on the filter are refused.
		 */
		@Test
		@DisplayName("refuses conflicting reference filters")
		void shouldRefuseConflictingReferenceFilters() {
			final EvitaRequest request = createFetchRequest(
				referenceContent(
					"category",
					filterBy(entityPrimaryKeyInSet(1)),
					entityFetch(attributeContent("code"))
				),
				referenceContent(
					"category",
					filterBy(entityPrimaryKeyInSet(2)),
					entityFetch(attributeContent("name"))
				)
			);

			assertThrows(
				EvitaInvalidUsageException.class,
				request::getEntityRequirement
			);
		}

		/**
		 * Verifies two reference contents whose reference name sets
		 * overlap without being equal are folded per reference name,
		 * so that the shared reference carries both bodies and the
		 * exclusive ones keep their own.
		 */
		@Test
		@DisplayName("unites overlapping reference name sets per name")
		void shouldUniteOverlappingReferenceNameSetsPerName() {
			final EvitaRequest request = createFetchRequest(
				referenceContent(
					new String[]{"brand", "category"},
					entityFetch(attributeContent("code"))
				),
				referenceContent(
					new String[]{"category", "parameter"},
					entityFetch(attributeContent("name"))
				)
			);

			final Map<String, RequirementContext> referenceFetch =
				request.getReferenceEntityFetch();
			assertEquals(3, referenceFetch.size());
			assertEquals(
				Set.of("code"),
				attributeContentOf(
					referenceFetch.get("brand").entityFetch()
				).getAttributeNamesAsSet()
			);
			assertEquals(
				Set.of("code", "name"),
				attributeContentOf(
					referenceFetch.get("category").entityFetch()
				).getAttributeNamesAsSet()
			);
			assertEquals(
				Set.of("name"),
				attributeContentOf(
					referenceFetch.get("parameter").entityFetch()
				).getAttributeNamesAsSet()
			);
		}

		/**
		 * Verifies two reference contents whose reference name sets
		 * overlap are still refused when they disagree on the filter
		 * applied to the reference they share.
		 */
		@Test
		@DisplayName("refuses conflicting filters on an overlapping name")
		void shouldRefuseConflictingFilterOnOverlappingReferenceName() {
			final EvitaRequest request = createFetchRequest(
				filteredReferenceContent(
					filterBy(entityPrimaryKeyInSet(1)),
					"brand", "category"
				),
				filteredReferenceContent(
					filterBy(entityPrimaryKeyInSet(2)),
					"category", "parameter"
				)
			);

			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				request::getReferenceEntityFetch
			);
			assertTrue(
				exception.getMessage()
					.contains("different filter constraints"),
				exception.getMessage()
			);
		}

		/**
		 * Verifies the fetch found in the query is handed over
		 * untouched when it holds no duplicates.
		 */
		@Test
		@DisplayName("keeps fetch identity without duplicates")
		void shouldKeepFetchIdentityWithoutDuplicates() {
			final EntityFetch entityFetch = entityFetch(
				attributeContent("code"),
				referenceContent("category")
			);
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch)
				)
			);

			assertSame(
				entityFetch, request.getEntityRequirement()
			);
		}

		/**
		 * Verifies the reduced fetch replaces the original one while
		 * the query itself keeps what the client sent.
		 */
		@Test
		@DisplayName("reduces fetch but keeps query verbatim")
		void shouldReduceFetchButKeepQueryVerbatim() {
			final EntityFetch entityFetch = entityFetch(
				attributeContent("code"),
				attributeContent("name")
			);
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch)
				)
			);

			final EntityFetch reduced =
				request.getEntityRequirement();
			assertNotNull(reduced);
			assertNotSame(entityFetch, reduced);
			assertEquals(1, reduced.getRequirements().length);
			assertEquals(
				Set.of("code", "name"),
				attributeContentOf(reduced)
					.getAttributeNamesAsSet()
			);
			assertTrue(
				request.isRequiresEntityAttributes()
			);
			assertEquals(
				Set.of("code", "name"),
				request.getEntityAttributeSet()
			);

			// the query still carries the two original requirements
			final EntityFetch fetchInQuery =
				QueryUtils.findRequire(
					request.getQuery(),
					EntityFetch.class,
					SeparateEntityContentRequireContainer.class
				);
			assertSame(entityFetch, fetchInQuery);
			assertEquals(
				2, entityFetch.getRequirements().length
			);
		}

		/**
		 * Verifies a derived request reduces the requirements it is
		 * handed.
		 */
		@Test
		@DisplayName("reduces requirements of a derived request")
		void shouldReduceRequirementsOfDerivedRequest() {
			final EvitaRequest request = createRequest(
				query(collection("product"))
			);

			final EvitaRequest derived = request.deriveCopyWith(
				"category",
				entityFetch(
					attributeContent("code"),
					attributeContent("name")
				)
			);

			final EntityFetch derivedFetch =
				derived.getEntityRequirement();
			assertNotNull(derivedFetch);
			assertEquals(
				1, derivedFetch.getRequirements().length
			);
			assertTrue(
				derived.isRequiresEntityAttributes()
			);
			assertEquals(
				Set.of("code", "name"),
				derived.getEntityAttributeSet()
			);
		}
		/**
		 * Verifies the fetch is handed over untouched when a kind
		 * repeats but nothing combines.
		 */
		@Test
		@DisplayName("keeps fetch identity when a repeated kind does not combine")
		void shouldKeepFetchIdentityWhenRepeatedKindIsNotCombinable() {
			final EntityFetch entityFetch = entityFetch(
				referenceContent("category"),
				referenceContent("brand")
			);
			final EvitaRequest request = createRequest(
				query(
					collection("product"),
					require(entityFetch)
				)
			);

			assertSame(
				entityFetch, request.getEntityRequirement()
			);
		}

		/**
		 * Verifies the reduction is single level - a duplicate
		 * nested inside a referenceContent survives in the request
		 * and is folded only when the sub-request is derived.
		 */
		@Test
		@DisplayName("reduces a nested fetch only when the sub-request is derived")
		void shouldReduceNestedFetchOnlyWhenSubRequestIsDerived() {
			final EvitaRequest request = createFetchRequest(
				referenceContent(
					"category",
					entityFetch(
						attributeContent("code"),
						attributeContent("name")
					)
				)
			);

			final RequirementContext categoryContext =
				request.getReferenceEntityFetch().get("category");
			assertNotNull(categoryContext);
			final EntityFetch nestedFetch =
				categoryContext.entityFetch();
			assertNotNull(nestedFetch);
			// the top level holds a single referenceContent, so no fold happens and the nested fetch is untouched
			assertEquals(
				2, nestedFetch.getRequirements().length
			);

			final EvitaRequest derived = request.deriveCopyWith(
				"category", nestedFetch
			);
			final EntityFetch derivedFetch =
				derived.getEntityRequirement();
			assertNotNull(derivedFetch);
			assertEquals(
				1, derivedFetch.getRequirements().length
			);
			assertEquals(
				Set.of("code", "name"),
				attributeContentOf(derivedFetch)
					.getAttributeNamesAsSet()
			);
		}

		/**
		 * Verifies a conflict two levels down surfaces when the
		 * sub-request is derived, not when the request is built.
		 */
		@Test
		@DisplayName("refuses conflicting nested reference filters when derived")
		void shouldRefuseConflictingNestedReferenceFiltersWhenDerived() {
			final EvitaRequest request = createFetchRequest(
				referenceContent(
					"category",
					entityFetch(
						referenceContent(
							"brand",
							filterBy(entityPrimaryKeyInSet(1))
						),
						referenceContent(
							"brand",
							filterBy(entityPrimaryKeyInSet(2))
						)
					)
				)
			);

			final RequirementContext categoryContext =
				request.getReferenceEntityFetch().get("category");
			assertNotNull(categoryContext);
			final EntityFetch nestedFetch =
				categoryContext.entityFetch();
			assertNotNull(nestedFetch);

			assertThrows(
				EvitaInvalidUsageException.class,
				() -> request.deriveCopyWith("category", nestedFetch)
			);
		}

		/**
		 * Verifies a reference named twice inside a single
		 * requirement claims its slot once.
		 */
		@Test
		@DisplayName("accepts a reference name repeated within one requirement")
		void shouldAcceptReferenceNameRepeatedWithinOneRequirement() {
			final EvitaRequest request = createFetchRequest(
				referenceContent("brand", "brand")
			);

			final Map<String, RequirementContext> referenceEntityFetch =
				request.getReferenceEntityFetch();
			assertEquals(1, referenceEntityFetch.size());
			assertNotNull(referenceEntityFetch.get("brand"));
		}

		/**
		 * Verifies a stop constraint written on one side only does
		 * not narrow the parent chain the other side asked for.
		 */
		@Test
		@DisplayName("drops a hierarchy stop constraint present on a single side only")
		@Tag(HIERARCHY)
		void shouldDropHierarchyStopAtPresentOnSingleSideOnly() {
			final EvitaRequest request = createFetchRequest(
				hierarchyContent(),
				hierarchyContent(stopAt(level(2)))
			);

			final HierarchyContent hierarchyContent =
				request.getHierarchyContent();
			assertNotNull(hierarchyContent);
			assertTrue(
				hierarchyContent.getStopAt().isEmpty()
			);
		}

		/**
		 * Verifies a refused request fails the same way however
		 * many times it is asked.
		 */
		@Test
		@DisplayName("refuses an aborted request the same way on every call")
		void shouldRefuseAbortedRequestTheSameWayOnEveryCall() {
			final EvitaRequest request = createFetchRequest(
				namedReferenceContent(
					"alias", "category",
					entityFetch(attributeContent("code"))
				),
				filteredReferenceContent(
					filterBy(entityPrimaryKeyInSet(1)),
					"brand", "category"
				),
				filteredReferenceContent(
					filterBy(entityPrimaryKeyInSet(2)),
					"category", "parameter"
				)
			);

			final EvitaInvalidUsageException firstAttempt = assertThrows(
				EvitaInvalidUsageException.class,
				request::getReferenceEntityFetch
			);
			assertTrue(
				firstAttempt.getMessage()
					.contains("different filter constraints"),
				firstAttempt.getMessage()
			);
			final EvitaInvalidUsageException secondAttempt = assertThrows(
				EvitaInvalidUsageException.class,
				request::getReferenceEntityFetch
			);
			assertEquals(firstAttempt.getMessage(), secondAttempt.getMessage());
		}
	}

	@Nested
	@DisplayName("Reference key narrowing")
	class ReferenceKeyNarrowing {

		@Test
		@DisplayName("A key set at the filter's conjunctive root bounds the reference")
		void shouldNarrowOnRootKeySet() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(entityPrimaryKeyInSet(30, 10, 20)),
								entityFetch(attributeContentAll())
							)
						)
					)
				)
			);

			// sorted on the way out, because the decoder binary-searches it
			assertArrayEquals(new int[]{10, 20, 30}, request.getReferenceKeyNarrowing().get("products"));
		}

		@Test
		@DisplayName("A key set nested in an `or` bounds nothing")
		void shouldNotNarrowForPkConstraintNestedInOr() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(
									or(
										entityPrimaryKeyInSet(10, 20),
										attributeEquals("code", "whatever")
									)
								),
								entityFetch(attributeContentAll())
							)
						)
					)
				)
			);

			// the `or` admits entities outside the key set, so bounding the decode by it would drop real matches
			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("A key set nested in a `not` bounds nothing")
		void shouldNotNarrowForPkConstraintNestedInNot() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(not(entityPrimaryKeyInSet(10, 20))),
								entityFetch(attributeContentAll())
							)
						)
					)
				)
			);

			// a negated key set names exactly what must NOT be returned - the inverse of a bound
			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("Several key sets at one root intersect, because the conjunction admits only what all admit")
		void shouldIntersectSeveralRootKeySets() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(
									entityPrimaryKeyInSet(10, 20, 30),
									entityPrimaryKeyInSet(20, 30, 40)
								),
								entityFetch(attributeContentAll())
							)
						)
					)
				)
			);

			assertArrayEquals(new int[]{20, 30}, request.getReferenceKeyNarrowing().get("products"));
		}

		@Test
		@DisplayName("Two requirements naming one reference union their key sets")
		void shouldUnionKeySetsOfTwoRequirements() {
			// carried by NAMED requirements: two unnamed requirements differing in filter are refused outright
			// by ReferenceContent#combineWith, so the only way two differently-filtered requirements over one
			// reference name reach the request is through instance names - which is what a GraphQL alias
			// produces, and the key narrowing has to union across them all the same
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							namedReferenceContent(
								"first", filterBy(entityPrimaryKeyInSet(10, 20)), "products"
							),
							namedReferenceContent(
								"second", filterBy(entityPrimaryKeyInSet(20, 30)), "products"
							)
						)
					)
				)
			);

			// the caller sees the union of what the requirements matched, so the decode must cover the union
			assertArrayEquals(new int[]{10, 20, 30}, request.getReferenceKeyNarrowing().get("products"));
		}

		@Test
		@DisplayName("One requirement wanting the reference in full un-narrows it for all of them")
		void shouldNotNarrowWhenAnyRequirementWantsTheWholeReference() {
			// NAMED requirements for the same reason as above - one filtered, one asking for the whole reference
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							namedReferenceContent(
								"filtered", filterBy(entityPrimaryKeyInSet(10, 20)), "products"
							),
							// no filter at all - this one wants every `products` reference
							new ReferenceContent(
								"unfiltered", ManagedReferencesBehaviour.ANY, new String[]{"products"},
								new RequireConstraint[]{entityFetch(attributeContentAll())},
								new Constraint<?>[0]
							)
						)
					)
				)
			);

			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("A default referenceContent() asks for everything and disables narrowing entirely")
		void shouldNotNarrowUnderDefaultReferenceRequirement() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(entityPrimaryKeyInSet(10, 20)),
								entityFetch(attributeContentAll())
							),
							// names no reference at all => every reference of every name
							referenceContentAll()
						)
					)
				)
			);

			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("Narrowing is tracked per reference name, never pooled across names")
		void shouldKeepNarrowingPerName() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								filterBy(entityPrimaryKeyInSet(10)),
								entityFetch(attributeContentAll())
							),
							referenceContent(
								"categories",
								filterBy(entityPrimaryKeyInSet(20)),
								entityFetch(attributeContentAll())
							)
						)
					)
				)
			);

			assertArrayEquals(new int[]{10}, request.getReferenceKeyNarrowing().get("products"));
			assertArrayEquals(new int[]{20}, request.getReferenceKeyNarrowing().get("categories"));
			// one name being narrowed must not un-narrow or widen the other
			assertEquals(2, request.getReferenceKeyNarrowing().size());
		}

		@Test
		@DisplayName("A requirement carrying no filter bounds nothing")
		void shouldNotNarrowWithoutAFilter() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(entityFetch(referenceContent("products", entityFetch(attributeContentAll()))))
				)
			);

			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("A request asking for no entity body at all narrows nothing")
		void shouldNotNarrowWithoutAnEntityRequirement() {
			final EvitaRequest request = createRequest(query(collection("parameterValue")));

			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("A named requirement bounds its reference the same way an unnamed one does")
		void shouldNarrowOnRootKeySetOfANamedRequirement() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							namedReferenceContent(
								"productAlias",
								filterBy(entityPrimaryKeyInSet(30, 10, 20)),
								"products"
							)
						)
					)
				)
			);

			// an externally issued query carries an instance name on every requirement - a GraphQL field alias or
			// a REST projection name becomes one - so this is the shape the narrowing meets in production
			assertArrayEquals(new int[]{10, 20, 30}, request.getReferenceKeyNarrowing().get("products"));
		}

		@Test
		@DisplayName("A named and an unnamed requirement disagreeing un-narrows the reference")
		void shouldUnNarrowWhenANamedAndAnUnnamedRequirementDisagree() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							namedReferenceContent(
								"productAlias",
								filterBy(entityPrimaryKeyInSet(10, 20)),
								"products"
							),
							// no filter at all - this one wants every `products` reference
							referenceContent("products", entityFetch(attributeContentAll()))
						)
					)
				)
			);

			// the rule spans both requirement kinds, which is exactly where the two code paths meet
			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		@Test
		@DisplayName("One filter on a multi name requirement bounds every name it lists")
		void shouldApplyOneFilterToEveryNameOfAMultiNameRequirement() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							new ReferenceContent(
								null,
								ManagedReferencesBehaviour.ANY,
								new String[]{"products", "categories"},
								new RequireConstraint[]{entityFetch(attributeContentAll())},
								new Constraint<?>[]{filterBy(entityPrimaryKeyInSet(10, 20))}
							)
						)
					)
				)
			);

			assertArrayEquals(new int[]{10, 20}, request.getReferenceKeyNarrowing().get("products"));
			assertArrayEquals(new int[]{10, 20}, request.getReferenceKeyNarrowing().get("categories"));
			assertEquals(2, request.getReferenceKeyNarrowing().size());
		}

		@Test
		@DisplayName("A nested requirement's key set never bounds the outer level")
		void shouldNotLeakANestedRequirementsNarrowingToTheOuterLevel() {
			final EvitaRequest request = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(
								"products",
								entityFetch(
									referenceContent(
										"tags",
										filterBy(entityPrimaryKeyInSet(1)),
										entityFetch(attributeContentAll())
									)
								)
							)
						)
					)
				)
			);

			// `tags` belongs to the referenced entity's own fetch, one level down - bounding the outer decode by
			// an inner level's keys would skip references the outer level asked for in full
			assertNull(request.getReferenceKeyNarrowing().get("tags"));
			assertTrue(request.getReferenceKeyNarrowing().isEmpty());
		}

		/**
		 * Builds the named reference content a query carrying reference content instance names produces, which the
		 * {@link io.evitadb.api.query.QueryConstraints} factory methods have no shorthand for.
		 *
		 * @param instanceName  instance name (alias) the requirement carries
		 * @param filterBy      filter bounding the referenced entities
		 * @param referenceName name of the reference the requirement asks for
		 * @return the named reference content requirement
		 */
		@Nonnull
		private ReferenceContent namedReferenceContent(
			@Nonnull String instanceName,
			@Nonnull FilterBy filterBy,
			@Nonnull String referenceName
		) {
			return new ReferenceContent(
				instanceName,
				ManagedReferencesBehaviour.ANY,
				new String[]{referenceName},
				new RequireConstraint[]{entityFetch(attributeContentAll())},
				new Constraint<?>[]{filterBy}
			);
		}
	}

	@Nested
	@DisplayName("Reference key narrowing resolved against the owner's schema")
	class SchemaAwareReferenceKeyNarrowing {
		private static final String PRODUCTS = "products";
		private static final String CATEGORIES = "categories";
		private static final String POSITION = "position";

		@Test
		@DisplayName("Without a schema the narrowing of the query stays as it is")
		void shouldKeepNarrowingWhenNoSchemaIsGiven() {
			final EvitaRequest request = narrowedRequest(orderBy(attributeNatural(POSITION)));

			final Map<String, int[]> narrowing = request.getReferenceKeyNarrowing(null);

			// nothing can tell the predecessor ordering apart without the attribute's type
			assertArrayEquals(new int[]{10, 20}, narrowing.get(PRODUCTS));
			assertArrayEquals(new int[]{30}, narrowing.get(CATEGORIES));
		}

		@Test
		@DisplayName("A reference ordered by a referenced-entity predecessor is decoded whole")
		void shouldDecodeWholeWhenOrderedByReferencedEntityPredecessor() {
			final EvitaRequest request = narrowedRequest(orderBy(attributeNatural(POSITION)));

			final Map<String, int[]> narrowing = request.getReferenceKeyNarrowing(
				schemaWithPosition(ReferencedEntityPredecessor.class)
			);

			// the rows the filter hides still carry links of the chain the visible rows are ranked by
			assertNull(narrowing.get(PRODUCTS));
			assertArrayEquals(new int[]{30}, narrowing.get(CATEGORIES));
		}

		@Test
		@DisplayName("A reference ordered by an ordinary sortable attribute keeps its keys")
		void shouldKeepKeysWhenOrderedByOrdinaryAttribute() {
			final EvitaRequest request = narrowedRequest(orderBy(attributeNatural(POSITION)));

			final Map<String, int[]> narrowing = request.getReferenceKeyNarrowing(schemaWithPosition(Integer.class));

			assertArrayEquals(new int[]{10, 20}, narrowing.get(PRODUCTS));
			assertArrayEquals(new int[]{30}, narrowing.get(CATEGORIES));
		}

		@Test
		@DisplayName("An ordering by the referenced entity's attribute of the same name keeps the keys")
		void shouldKeepKeysWhenPredecessorNameIsOrderedInsideEntityProperty() {
			final EvitaRequest request = narrowedRequest(orderBy(entityProperty(attributeNatural(POSITION))));

			final Map<String, int[]> narrowing = request.getReferenceKeyNarrowing(
				schemaWithPosition(ReferencedEntityPredecessor.class)
			);

			// inside `entityProperty` the name refers to the referenced entity's attribute, not the reference's one
			assertArrayEquals(new int[]{10, 20}, narrowing.get(PRODUCTS));
		}

		@Test
		@DisplayName("A named requirement carried over from another request decodes the reference whole")
		void shouldDecodeWholeWhenCarriedAliasOrdersByReferencedEntityPredecessor() {
			final EvitaRequest request = narrowedRequest(orderBy(entityPrimaryKeyNatural(OrderDirection.DESC)));
			final EvitaRequest earlierRequest = createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							new ReferenceContent(
								"orderedProducts",
								ManagedReferencesBehaviour.ANY,
								new String[]{PRODUCTS},
								new RequireConstraint[]{entityFetch(attributeContentAll())},
								new Constraint<?>[]{orderBy(attributeNatural(POSITION))}
							)
						)
					)
				)
			);
			final EntitySchemaContract schema = schemaWithPosition(ReferencedEntityPredecessor.class);

			final Map<String, int[]> enrichedNarrowing = request.getReferenceKeyNarrowing(
				schema, earlierRequest.getNamedReferenceEntityFetch()
			);
			final Map<String, int[]> ownNarrowing = request.getReferenceKeyNarrowing(schema);

			assertNull(enrichedNarrowing.get(PRODUCTS));
			assertArrayEquals(new int[]{30}, enrichedNarrowing.get(CATEGORIES));
			// the carried alias belongs to that one enrichment and must not leak into the request's own resolution
			assertArrayEquals(new int[]{10, 20}, ownNarrowing.get(PRODUCTS));
		}

		@Test
		@DisplayName("Each schema gets its own resolution, even when one request is resolved against several")
		void shouldResolveAgainWhenSchemaChanges() {
			final EvitaRequest request = narrowedRequest(orderBy(attributeNatural(POSITION)));
			final EntitySchemaContract predecessorSchema = schemaWithPosition(ReferencedEntityPredecessor.class);
			final EntitySchemaContract integerSchema = schemaWithPosition(Integer.class);

			final Map<String, int[]> first = request.getReferenceKeyNarrowing(predecessorSchema);
			final Map<String, int[]> second = request.getReferenceKeyNarrowing(integerSchema);
			final Map<String, int[]> third = request.getReferenceKeyNarrowing(predecessorSchema);

			assertEquals(Set.of(CATEGORIES), first.keySet());
			assertEquals(Set.of(PRODUCTS, CATEGORIES), second.keySet());
			assertEquals(Set.of(CATEGORIES), third.keySet());
		}

		/**
		 * Builds a request binding `products` to keys 10 and 20 with the passed ordering, and `categories` to key 30.
		 *
		 * @param productOrder ordering of the `products` references
		 * @return the request
		 */
		@Nonnull
		private EvitaRequest narrowedRequest(@Nonnull OrderBy productOrder) {
			return createRequest(
				query(
					collection("parameterValue"),
					require(
						entityFetch(
							referenceContent(PRODUCTS, filterBy(entityPrimaryKeyInSet(20, 10)), productOrder),
							referenceContent(CATEGORIES, filterBy(entityPrimaryKeyInSet(30)))
						)
					)
				)
			);
		}

		/**
		 * Builds an owner schema whose `products` reference carries a sortable `position` attribute of the passed
		 * type, next to a `categories` reference without attributes.
		 *
		 * @param positionType type of the `position` attribute
		 * @return the schema
		 */
		@Nonnull
		private EntitySchemaContract schemaWithPosition(@Nonnull Class<? extends Serializable> positionType) {
			return new InternalEntitySchemaBuilder(
				CatalogSchema._internalBuild(
					"testCatalog", Map.of(), null, EnumSet.allOf(CatalogEvolutionMode.class),
					EmptyEntitySchemaAccessor.INSTANCE
				),
				EntitySchema._internalBuild("parameterValue")
			)
				.withReferenceTo(PRODUCTS, "product", Cardinality.ZERO_OR_MORE, reference -> reference
					.indexedForFiltering()
					.withAttribute(POSITION, positionType, attribute -> attribute.sortable()))
				.withReferenceTo(CATEGORIES, "category", Cardinality.ZERO_OR_MORE)
				.toInstance();
		}
	}

}
