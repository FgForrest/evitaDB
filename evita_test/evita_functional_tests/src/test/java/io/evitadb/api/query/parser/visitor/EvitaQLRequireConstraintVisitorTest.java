/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.api.query.parser.visitor;

import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryConstraints;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.parser.DefaultQueryParser;
import io.evitadb.api.query.parser.ParseContext;
import io.evitadb.api.query.parser.ParseMode;
import io.evitadb.api.query.parser.ParserExecutor;
import io.evitadb.api.query.parser.ParserFactory;
import io.evitadb.api.query.parser.exception.EvitaSyntaxException;
import io.evitadb.api.query.require.*;
import io.evitadb.api.query.visitor.PrettyPrintingVisitor.StringWithParameters;
import io.evitadb.dataType.Scope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.filter.AttributeSpecialValue.NULL;
import static io.evitadb.api.query.require.FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
import static io.evitadb.api.query.require.FacetRelationType.CONJUNCTION;
import static io.evitadb.api.query.require.FacetRelationType.DISJUNCTION;
import static io.evitadb.api.query.require.FacetRelationType.EXCLUSIVITY;
import static io.evitadb.api.query.require.FacetRelationType.NEGATION;
import static io.evitadb.api.query.require.FacetStatisticsDepth.COUNTS;
import static io.evitadb.api.query.require.FacetStatisticsDepth.IMPACT;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link EvitaQLRequireConstraintVisitor}
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2021
 */
@Tag(CONTRACT)
@Tag(QUERY)
class EvitaQLRequireConstraintVisitorTest {

	@Test
	void shouldParseRequireContainerConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("require(entityFetch())");
		assertEquals(require(entityFetch()), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("require(entityFetch(attributeContentAll()))");
		assertEquals(require(entityFetch(attributeContentAll())), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("require (  entityFetch(  attributeContentAll() )  )");
		assertEquals(require(entityFetch(attributeContentAll())), constraint3);

		final RequireConstraint constraint4 = DefaultQueryParser.getInstance()
			.parseRequireConstraintListUnsafe("require()").get(0);
		assertEquals(require(), constraint4);
	}

	@Test
	void shouldNotParseRequireContainerConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("require"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("require('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("require(attributeEquals('a',1))"));
	}

	@Test
	void shouldParsePageConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("page(10,20)");
		assertEquals(page(10, 20), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("page (  10 ,20 )");
		assertEquals(page(10, 20), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("page(?,?)", 10, 20);
		assertEquals(page(10, 20), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("page(@page,@size)", Map.of("page", 10, "size", 20));
		assertEquals(page(10, 20), constraint4);
	}

	@Test
	void shouldParsePageConstraintWithSpacing() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("page(10,20,spacing(gap(1,'true')))");
		assertEquals(page(10, 20, spacing(gap(1, "true"))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("page (  10 ,20 , spacing ( gap ( 1 , 'true' ) ) )");
		assertEquals(page(10, 20, spacing(gap(1, "true"))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("page(?,?,spacing(gap(?,?)))", 10, 20, 1, "true");
		assertEquals(page(10, 20, spacing(gap(1, "true"))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint(
			"page(@page,@size,spacing(gap(@gapSize,@expression)))",
			Map.of("page", 10, "size", 20, "gapSize", 1, "expression", "true")
		);
		assertEquals(page(10, 20, spacing(gap(1, "true"))), constraint4);
	}

	@Test
	void shouldNotParsePageConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("page(10,20)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("page(?,?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("page(@page,@size)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("page"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("page()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("page(1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("page('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("page(1,'a')"));
	}

	@Test
	void shouldNotParseSpacing() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("spacing(gap(10,20))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("spacing(gap(?,?))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("spacing(gap(@page,@size))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("spacing"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("gap"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("spacing(page(1, 12))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("spacing(gap(1))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("spacing(gap('a', 1))"));
	}

	@Test
	void shouldParseStripConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("strip(10,20)");
		assertEquals(strip(10, 20), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("strip(   5  , 30  )");
		assertEquals(strip(5, 30), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("strip(?,?)", 10, 20);
		assertEquals(strip(10, 20), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("strip(@off,@size)", Map.of("off", 10, "size", 20));
		assertEquals(strip(10, 20), constraint4);
	}

	@Test
	void shouldNotParseStripConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("strip(10,20)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("strip(?,?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("strip(@off,@size)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("strip"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("strip()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("strip(1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("strip('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("strip(1,'a')"));
	}

	@Test
	void shouldParseEntityFetchConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("entityFetch()");
		assertEquals(entityFetch(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("entityFetch (  )");
		assertEquals(entityFetch(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("entityFetch(attributeContentAll(),associatedDataContentAll())");
		assertEquals(entityFetch(attributeContentAll(), associatedDataContentAll()), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("entityFetch(  attributeContentAll  (   ) ,   associatedDataContentAll   ( ) )");
		assertEquals(entityFetch(attributeContentAll(), associatedDataContentAll()), constraint4);
	}

	@Test
	void shouldNotParseEntityFetchConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("entityFetch"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("entityFetch('a')"));
	}

	@Test
	void shouldParseEntityGroupFetchConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("entityGroupFetch()");
		assertEquals(entityGroupFetch(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("entityGroupFetch (  )");
		assertEquals(entityGroupFetch(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("entityGroupFetch(attributeContentAll(),associatedDataContentAll())");
		assertEquals(entityGroupFetch(attributeContentAll(), associatedDataContentAll()), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("entityGroupFetch(  attributeContentAll  (   ) ,   associatedDataContentAll   ( ) )");
		assertEquals(entityGroupFetch(attributeContentAll(), associatedDataContentAll()), constraint4);
	}

	@Test
	void shouldNotParseEntityGroupFetchConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("entityGroupFetch"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("entityGroupFetch('a')"));
	}

	@Test
	void shouldParseAttributeContentConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("attributeContentAll()");
		assertEquals(attributeContentAll(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("attributeContentAll (  )");
		assertEquals(attributeContentAll(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("attributeContent('a')");
		assertEquals(attributeContent("a"), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("attributeContent('a','b','c')");
		assertEquals(attributeContent("a", "b", "c"), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraintUnsafe("attributeContent (  'a' ,'b'  ,  'c' )");
		assertEquals(attributeContent("a", "b", "c"), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("attributeContent(?)", "a");
		assertEquals(attributeContent("a"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("attributeContent(@attr)", Map.of("attr", "a"));
		assertEquals(attributeContent("a"), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("attributeContent(?)", List.of("a", "b"));
		assertEquals(attributeContent("a", "b"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("attributeContent(@attr)", Map.of("attr", List.of("a", "b")));
		assertEquals(attributeContent("a", "b"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("attributeContent(?,?)", "a", "b");
		assertEquals(attributeContent("a", "b"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("attributeContent(@attr1,@attr2)", Map.of("attr1", "a", "attr2", "b"));
		assertEquals(attributeContent("a", "b"), constraint11);
	}

	@Test
	void shouldNotParseAttributeContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeContentAll"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeContentAll('a',1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeContent('a',1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeContent()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeContent('a')"));
	}

	@Test
	void shouldParsePriceContentConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("priceContentAll()");
		assertEquals(priceContentAll(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("priceContent(ALL)");
		assertEquals(priceContentAll(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("priceContent (  ALL )");
		assertEquals(priceContentAll(), constraint3);

		final RequireConstraint constraint5 = parseRequireConstraint("priceContent(?)", PriceContentMode.ALL);
		assertEquals(priceContentAll(), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("priceContent(@mode)", Map.of("mode", PriceContentMode.ALL));
		assertEquals(priceContentAll(), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("priceContentRespectingFilter()");
		assertEquals(priceContentRespectingFilter(), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe("priceContent(RESPECTING_FILTER)");
		assertEquals(priceContentRespectingFilter(), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe("priceContent (  RESPECTING_FILTER )");
		assertEquals(priceContentRespectingFilter(), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("priceContent(?)", PriceContentMode.RESPECTING_FILTER);
		assertEquals(priceContentRespectingFilter(), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("priceContent(@mode)", Map.of("mode", PriceContentMode.RESPECTING_FILTER));
		assertEquals(priceContentRespectingFilter(), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("priceContentRespectingFilter('vip')");
		assertEquals(priceContentRespectingFilter("vip"), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraintUnsafe("priceContent(RESPECTING_FILTER, 'vip')");
		assertEquals(priceContentRespectingFilter("vip"), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraintUnsafe("priceContentRespectingFilter (  'vip' )");
		assertEquals(priceContentRespectingFilter("vip"), constraint14);

		final RequireConstraint constraint15 = parseRequireConstraint("priceContentRespectingFilter(?)", "vip");
		assertEquals(priceContentRespectingFilter("vip"), constraint15);

		final RequireConstraint constraint16 = parseRequireConstraint("priceContentRespectingFilter(@pl)", Map.of("pl", "vip"));
		assertEquals(priceContentRespectingFilter("vip"), constraint16);

		final RequireConstraint constraint17 = parseRequireConstraintUnsafe("priceContent(NONE, 'vip')");
		assertEquals(new PriceContent(PriceContentMode.NONE, "vip"), constraint17);

		final RequireConstraint constraint18 = parseRequireConstraint("priceContent(?, ?)", PriceContentMode.NONE, "vip");
		assertEquals(new PriceContent(PriceContentMode.NONE, "vip"), constraint18);
	}

	@Test
	void shouldNotParsePriceContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceContent(ALL)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceContent(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceContent(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceContent('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceContent(ALL, 'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContent"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContent()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContent(AA)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContent(ALL,1)"));
	}

	@Test
	void shouldParsePriceContentAllConstraint() {
		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("priceContentAll()");
		assertEquals(priceContentAll(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("priceContentAll (   )");
		assertEquals(priceContentAll(), constraint3);
	}

	@Test
	void shouldNotParsePriceContentAllConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContentAll"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceContentAll('a')"));
	}

	@Test
	void shouldParseAssociatedDataContentConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("associatedDataContent('a')");
		assertEquals(associatedDataContent("a"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("associatedDataContent(?,?,?)", "a", "b", "c");
		assertEquals(associatedDataContent("a", "b", "c"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("associatedDataContent (  ? , ?  , ? )", "a", "b", "c");
		assertEquals(associatedDataContent("a", "b", "c"), constraint3);

		final RequireConstraint constraint6 = parseRequireConstraint("associatedDataContent(?)", "a");
		assertEquals(associatedDataContent("a"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("associatedDataContent(@ad)", Map.of("ad", "a"));
		assertEquals(associatedDataContent("a"), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("associatedDataContent(?)", List.of("a", "b"));
		assertEquals(associatedDataContent("a", "b"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("associatedDataContent(@ad)", Map.of("ad", List.of("a", "b")));
		assertEquals(associatedDataContent("a", "b"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("associatedDataContent(?,?)", "a", "b");
		assertEquals(associatedDataContent("a", "b"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("associatedDataContent(@ad1,@ad2)", Map.of("ad1", "a", "ad2", "b"));
		assertEquals(associatedDataContent("a", "b"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraint("associatedDataContentAll()");
		assertEquals(associatedDataContentAll(), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("associatedDataContentAll (  )");
		assertEquals(associatedDataContentAll(), constraint13);
	}

	@Test
	void shouldNotParseAssociatedDataContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("associatedDataContent"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("associatedDataContent(1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("associatedDataContent('a',1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("associatedDataContent()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("associatedDataContent('a')"));
	}

	@Test
	void shouldParseReferenceContentConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("referenceContent('a')");
		assertEquals(referenceContent("a"), constraint1);

		final RequireConstraint constraint1aa = parseRequireConstraint("referenceContent(?)", "a");
		assertEquals(referenceContent("a"), constraint1aa);

		final RequireConstraint constraint1a = parseRequireConstraint("referenceContentWithAttributes(?, attributeContent(?))", "a", "order");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				attributeContent("order")
			),
			constraint1a
		);

		final RequireConstraint constraint1b = parseRequireConstraint("referenceContentWithAttributes(?)", "a");
		assertEquals(referenceContentWithAttributes("a"), constraint1b);

		final RequireConstraint constraint1c = parseRequireConstraint("referenceContentAllWithAttributes()");
		assertEquals(referenceContentAllWithAttributes(), constraint1c);

		final RequireConstraint constraint1d = parseRequireConstraint("referenceContentAllWithAttributes(attributeContent(?))", "a");
		assertEquals(referenceContentAllWithAttributes(attributeContent("a")), constraint1d);

		final RequireConstraint constraint2 = parseRequireConstraint("referenceContent(?,?,?)", "a", "b", "c");
		assertEquals(referenceContent("a", "b", "c"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("referenceContent (  ? , ?  , ? )", "a", "b", "c");
		assertEquals(referenceContent("a", "b", "c"), constraint3);

		final RequireConstraint constraint6 = parseRequireConstraint("referenceContent(?,?,?)", "BRAND", "CATEGORY", "stock");
		assertEquals(referenceContent("BRAND", "CATEGORY", "stock"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("referenceContent('a', filterBy(attributeEqualsTrue('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll())
			),
			constraint7
		);

		final RequireConstraint constraint7a = parseRequireConstraint("referenceContent(?, filterBy(attributeEqualsTrue(?)), entityFetch(attributeContentAll()))", "a", "code");
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll())
			),
			constraint7a
		);

		final RequireConstraint constraint8 = parseRequireConstraint("referenceContent(?)", "a");
		assertEquals(referenceContent("a"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("referenceContent(@et)", Map.of("et", "a"));
		assertEquals(referenceContent("a"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("referenceContent(?)", List.of("a", "b"));
		assertEquals(referenceContent("a", "b"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("referenceContent(@et)", Map.of("et", List.of("a", "b")));
		assertEquals(referenceContent("a", "b"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraint("referenceContent(?,?)", "a", "b");
		assertEquals(referenceContent("a", "b"), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("referenceContent(@et1,@et2)", Map.of("et1", "a", "et2", "b"));
		assertEquals(referenceContent("a", "b"), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"referenceContent(?,filterBy(attributeEquals(?,?)),entityFetch(attributeContent(?)))",
			"a",
			"code",
			"some",
			"code"
		);
		assertEquals(
			referenceContent("a", filterBy(attributeEquals("code", "some")), entityFetch(attributeContent("code"))),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraint("referenceContentAll()");
		assertEquals(referenceContentAll(), constraint15);

		final RequireConstraint constraint16 = parseRequireConstraint("referenceContentAll (  )");
		assertEquals(referenceContentAll(), constraint16);

		final RequireConstraint constraint17 = parseRequireConstraint("referenceContent(?, entityFetch(attributeContentAll()))", "a");
		assertEquals(
			referenceContent(
				"a",
				entityFetch(attributeContentAll())
			),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraintUnsafe("referenceContent('a', 'b', entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				new String[] {"a", "b"},
				entityFetch(attributeContentAll())
			),
			constraint18
		);

		final RequireConstraint constraint19 = parseRequireConstraint("referenceContent(?, ?, entityFetch(attributeContentAll()), entityGroupFetch())", "a", "b");
		assertEquals(
			referenceContent(
				new String[] {"a", "b"},
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint19
		);

		final RequireConstraint constraint20 = parseRequireConstraint("referenceContent(?, ?, entityGroupFetch())", "a", "b");
		assertEquals(
			referenceContent(
				new String[] {"a", "b"},
				entityGroupFetch()
			),
			constraint20
		);

		final RequireConstraint constraint21 = parseRequireConstraint("referenceContent(?, filterBy(attributeEqualsTrue(?)), entityFetch(attributeContentAll()), entityGroupFetch())", "a", "code");
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21
		);

		final RequireConstraint constraint21a = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), attributeContent(?), entityFetch(attributeContentAll()), entityGroupFetch())", "a", "code", "order");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEqualsTrue("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21a
		);

		final RequireConstraint constraint21b = parseRequireConstraintUnsafe("referenceContentWithAttributes('a', filterBy(attributeEqualsTrue('code')), entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21b
		);

		final RequireConstraint constraint21c = parseRequireConstraint("referenceContentAllWithAttributes(entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentAllWithAttributes(
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21c
		);

		final RequireConstraint constraint21d = parseRequireConstraint("referenceContentAllWithAttributes(attributeContent(?), entityFetch(attributeContentAll()), entityGroupFetch())", "a");
		assertEquals(
			referenceContentAllWithAttributes(
				attributeContent("a"),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21d
		);

		final RequireConstraint constraint22 = parseRequireConstraint("referenceContent(?, filterBy(attributeEqualsTrue(?)), entityGroupFetch(attributeContentAll()))", "a", "code");
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityGroupFetch(attributeContentAll())
			),
			constraint22
		);

		final RequireConstraint constraint22a = parseRequireConstraintUnsafe("referenceContentWithAttributes('a', filterBy(attributeEqualsTrue('code')), attributeContent('order'), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEqualsTrue("code")),
				attributeContent("order"),
				entityGroupFetch(attributeContentAll())
			),
			constraint22a
		);

		final RequireConstraint constraint22b = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), entityGroupFetch(attributeContentAll()))", "a", "code");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityGroupFetch(attributeContentAll())
			),
			constraint22b
		);

		final RequireConstraint constraint22c = parseRequireConstraint("referenceContentAllWithAttributes(entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				entityGroupFetch(attributeContentAll())
			),
			constraint22c
		);

		final RequireConstraint constraint22d = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(attributeContent('a'), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				attributeContent("a"),
				entityGroupFetch(attributeContentAll())
			),
			constraint22d
		);

		final RequireConstraint constraint23 = parseRequireConstraint("referenceContentAll(entityFetch(priceContentRespectingFilter()), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				entityFetch(priceContentRespectingFilter()),
				entityGroupFetch(attributeContentAll())
			),
			constraint23
		);

		final RequireConstraint constraint24 = parseRequireConstraint("referenceContentAll(entityFetch(priceContentRespectingFilter()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				entityFetch(priceContentRespectingFilter())
			),
			constraint24
		);

		final RequireConstraint constraint25 = parseRequireConstraint("referenceContentAll(entityGroupFetch(priceContentRespectingFilter()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				entityGroupFetch(priceContentRespectingFilter())
			),
			constraint25
		);

		final RequireConstraint constraint26 = parseRequireConstraint(
			"referenceContent(?,filterBy(attributeEquals(?,?)),entityFetch(attributeContent(?)),entityGroupFetch(attributeContent(?)))",
			"a",
			"code",
			"some",
			"code",
			"name"
		);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", "some")),
				entityFetch(attributeContent("code")),
				entityGroupFetch(attributeContent("name"))
			),
			constraint26
		);

		final RequireConstraint constraint27 = parseRequireConstraint("referenceContent(?, entityFetch(attributeContent(?)))", "a", "b");
		assertEquals(
			referenceContent(
				"a",
				entityFetch(attributeContent("b"))
			),
			constraint27
		);

		final RequireConstraint constraint28 = parseRequireConstraintUnsafe("referenceContent('a', orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				"a",
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint28
		);

		final RequireConstraint constraint28a = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), attributeContent(?), entityFetch(attributeContentAll()))", "a", "code", "order");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll())
			),
			constraint28a
		);

		final RequireConstraint constraint28b = parseRequireConstraintUnsafe("referenceContentWithAttributes('a', orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint28b
		);

		final RequireConstraint constraint28c = parseRequireConstraint("referenceContentAllWithAttributes(entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				entityFetch(attributeContentAll())
			),
			constraint28c
		);

		final RequireConstraint constraint28d = parseRequireConstraint("referenceContentAllWithAttributes(attributeContent(?), entityFetch(attributeContentAll()))", "a");
		assertEquals(
			referenceContentAllWithAttributes(
				attributeContent("a"),
				entityFetch(attributeContentAll())
			),
			constraint28d
		);

		final RequireConstraint constraint29 = parseRequireConstraintUnsafe("referenceContent('a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint29
		);

		final RequireConstraint constraint29a = parseRequireConstraint(
			"referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), orderBy(attributeNatural(?)), attributeContent(?), entityFetch(attributeContentAll()))",
			"a", "code", "code", "order"
		);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll())
			),
			constraint29a
		);

		final RequireConstraint constraint29b = parseRequireConstraint(
			"referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), orderBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			"a", "code", "code"
		);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint29b
		);

		final RequireConstraint constraint30 = parseRequireConstraint(
			"referenceContent(?, filterBy(attributeEqualsTrue(?)), orderBy(attributeNatural(?)))",
			"a", "code", "code"
		);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code"))
			),
			constraint30
		);

		final RequireConstraint constraint30a = parseRequireConstraint(
			"referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), orderBy(attributeNatural(?)), attributeContent(?))",
			"a", "code", "code", "order"
		);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				attributeContent("order")
			),
			constraint30a
		);

		final RequireConstraint constraint30b = parseRequireConstraint(
			"referenceContentWithAttributes(?, filterBy(attributeEqualsTrue(?)), orderBy(attributeNatural(?)))",
			"a", "code", "code"
		);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code"))
			),
			constraint30b
		);

		final RequireConstraint constraint31 = parseRequireConstraint("referenceContent(?, orderBy(attributeNatural(?)))", "a", "code");
		assertEquals(
			referenceContent(
				"a",
				orderBy(attributeNatural("code"))
			),
			constraint31
		);

		final RequireConstraint constraint31a = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), attributeContent(?))", "a", "code", "order");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order")
			),
			constraint31a
		);

		final RequireConstraint constraint31b = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)))", "a", "code");
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code"))
			),
			constraint31b
		);

		final RequireConstraint constraint32 = parseRequireConstraint("referenceContent(?, orderBy(attributeNatural(?)), page(?, ?))", "a", "code", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				orderBy(attributeNatural("code")),
				page(2, 40)
			),
			constraint32
		);

		final RequireConstraint constraint32a = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), attributeContent(?), page(?, ?))", "a", "code", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				page(2, 40)
			),
			constraint32a
		);

		final RequireConstraint constraint32b = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), page(?, ?))", "a", "code", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				page(2, 40)
			),
			constraint32b
		);

		final RequireConstraint constraint33 = parseRequireConstraint("referenceContent(?, orderBy(attributeNatural(?)), strip(?, ?))", "a", "code", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				orderBy(attributeNatural("code")),
				strip(2, 40)
			),
			constraint33
		);

		final RequireConstraint constraint33a = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), attributeContent(?), strip(?, ?))", "a", "code", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				strip(2, 40)
			),
			constraint33a
		);

		final RequireConstraint constraint33b = parseRequireConstraint("referenceContentWithAttributes(?, orderBy(attributeNatural(?)), strip(?, ?))", "a", "code", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				orderBy(attributeNatural("code")),
				strip(2, 40)
			),
			constraint33b
		);

		final RequireConstraint constraint34 = parseRequireConstraint("referenceContent(?, filterBy(attributeEquals(?, ?)), page(?, ?))", "a", "code", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", "a")),
				page(2, 40)
			),
			constraint34
		);

		final RequireConstraint constraint34a = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), attributeContent(?), page(?, ?))", "a", "code", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				attributeContent("order"),
				page(2, 40)
			),
			constraint34a
		);

		final RequireConstraint constraint34b = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), page(?, ?))", "a", "code", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				page(2, 40)
			),
			constraint34b
		);

		final RequireConstraint constraint35 = parseRequireConstraint("referenceContent(?, filterBy(attributeEquals(?, ?)), strip(?, ?))", "a", "code", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", "a")),
				strip(2, 40)
			),
			constraint35
		);

		final RequireConstraint constraint35a = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), attributeContent(?), strip(?, ?))", "a", "code", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				attributeContent("order"),
				strip(2, 40)
			),
			constraint35a
		);

		final RequireConstraint constraint35b = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), strip(?, ?))", "a", "code", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				strip(2, 40)
			),
			constraint35b
		);

		final RequireConstraint constraint36 = parseRequireConstraint("referenceContent(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), page(?, ?))", "a", "code", "a", "code", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				page(2, 40)
			),
			constraint36
		);

		final RequireConstraint constraint36a = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), attributeContent(?), page(?, ?))", "a", "code", "a", "code", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				page(2, 40)
			),
			constraint36a
		);

		final RequireConstraint constraint36b = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), page(?, ?))", "a", "code", "a", "code", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				page(2, 40)
			),
			constraint36b
		);

		final RequireConstraint constraint37 = parseRequireConstraint("referenceContent(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), strip(?, ?))", "a", "code", "a", "code", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				strip(2, 40)
			),
			constraint37
		);

		final RequireConstraint constraint37a = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), attributeContent(?), strip(?, ?))", "a", "code", "a", "code", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				strip(2, 40)
			),
			constraint37a
		);

		final RequireConstraint constraint37b = parseRequireConstraint("referenceContentWithAttributes(?, filterBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), strip(?, ?))", "a", "code", "a", "code", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				filterBy(attributeEquals("code", "a")),
				orderBy(attributeNatural("code")),
				strip(2, 40)
			),
			constraint37b
		);

		final RequireConstraint constraint38 = parseRequireConstraint("referenceContent(?, entityFetch(), page(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				entityFetch(),
				page(2, 40)
			),
			constraint38
		);

		final RequireConstraint constraint38a = parseRequireConstraint("referenceContentWithAttributes(?, entityFetch(), page(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				entityFetch(),
				page(2, 40)
			),
			constraint38a
		);

		final RequireConstraint constraint38b = parseRequireConstraint("referenceContentWithAttributes(?, attributeContent(?), entityFetch(), page(?, ?))", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				attributeContent("order"),
				entityFetch(),
				page(2, 40)
			),
			constraint38b
		);

		final RequireConstraint constraint39 = parseRequireConstraint("referenceContent(?, entityFetch(), strip(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				entityFetch(),
				strip(2, 40)
			),
			constraint39
		);

		final RequireConstraint constraint39a = parseRequireConstraint("referenceContentWithAttributes(?, entityFetch(), strip(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				entityFetch(),
				strip(2, 40)
			),
			constraint39a
		);

		final RequireConstraint constraint39b = parseRequireConstraint("referenceContentWithAttributes(?, attributeContent(?), entityFetch(), strip(?, ?))", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				attributeContent("order"),
				entityFetch(),
				strip(2, 40)
			),
			constraint39b
		);

		final RequireConstraint constraint40 = parseRequireConstraint("referenceContent(?, entityGroupFetch(), page(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				entityGroupFetch(),
				page(2, 40)
			),
			constraint40
		);

		final RequireConstraint constraint40a = parseRequireConstraint("referenceContentWithAttributes(?, entityGroupFetch(), page(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				entityGroupFetch(),
				page(2, 40)
			),
			constraint40a
		);

		final RequireConstraint constraint40b = parseRequireConstraint("referenceContentWithAttributes(?, attributeContent(?), entityGroupFetch(), page(?, ?))", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				attributeContent("order"),
				entityGroupFetch(),
				page(2, 40)
			),
			constraint40b
		);

		final RequireConstraint constraint41 = parseRequireConstraint("referenceContent(?, entityGroupFetch(), strip(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContent(
				"a",
				entityGroupFetch(),
				strip(2, 40)
			),
			constraint41
		);

		final RequireConstraint constraint41a = parseRequireConstraint("referenceContentWithAttributes(?, entityGroupFetch(), strip(?, ?))", "a", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				entityGroupFetch(),
				strip(2, 40)
			),
			constraint41a
		);

		final RequireConstraint constraint41b = parseRequireConstraint("referenceContentWithAttributes(?, attributeContent(?), entityGroupFetch(), strip(?, ?))", "a", "order", 2, 40);
		assertEquals(
			referenceContentWithAttributes(
				"a",
				attributeContent("order"),
				entityGroupFetch(),
				strip(2, 40)
			),
			constraint41b
		);

		final RequireConstraint constraint42 = parseRequireConstraint("referenceContentAll(?, strip(?, ?))", ManagedReferencesBehaviour.EXISTING, 2, 40);
		assertEquals(
			referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				strip(2, 40)
			),
			constraint42
		);

		final RequireConstraint constraint43 = parseRequireConstraint("referenceContentAll(?, entityGroupFetch(), strip(?, ?))", ManagedReferencesBehaviour.EXISTING, 2, 40);
		assertEquals(
			referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch(),
				strip(2, 40)
			),
			constraint43
		);

		final RequireConstraint constraint44 = parseRequireConstraint("referenceContentAll(?, entityGroupFetch())", ManagedReferencesBehaviour.EXISTING);
		assertEquals(
			referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch()
			),
			constraint44
		);

		final RequireConstraint constraint45 = parseRequireConstraint("referenceContentAllWithAttributes(?, strip(?, ?))", ManagedReferencesBehaviour.EXISTING, 2, 40);
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				strip(2, 40)
			),
			constraint45
		);

		final RequireConstraint constraint46 = parseRequireConstraint("referenceContentAllWithAttributes(?, entityGroupFetch(), strip(?, ?))", ManagedReferencesBehaviour.EXISTING, 2, 40);
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch(),
				strip(2, 40)
			),
			constraint46
		);

		final RequireConstraint constraint47 = parseRequireConstraint("referenceContentAllWithAttributes(?, entityGroupFetch())", ManagedReferencesBehaviour.EXISTING);
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch()
			),
			constraint47
		);

		final RequireConstraint constraint48 = parseRequireConstraint(
			"require(" +
					"entityFetch(" +
						"referenceContent(" +
							"?," +
							"entityFetch()," +
							"entityGroupFetch()," +
							"page(?, ?)" +
						")" +
					")" +
				")", "a", 2, 40);
		assertEquals(
			require(
				entityFetch(
					referenceContent(
						"a", entityFetch(), entityGroupFetch(),
						page(2, 40)
					)
				)
			),
			constraint48
		);
	}

	@Test
	void shouldParseComplexRequirement() {
		final RequireConstraint parsedConstraint = parseRequireConstraintUnsafe(
			"""
				require(
						page(1, 20),
						entityFetch(
							attributeContentAll(),
							priceContentRespectingFilter('reference', 'basic'),
							referenceContentWithAttributes(
								EXISTING,
								'master',
								filterBy(
									entityHaving(
										and(
											inScope(
												LIVE,
												or(
													attributeIs('validity', NULL),
													attributeInRangeNow('validity')
												)
											),
											attributeEquals('status', 'ACTIVE')
										)
									)
								)
							),
							referenceContentWithAttributes(
								EXISTING,
								'bundles',
								filterBy(
									entityHaving(
										and(
											inScope(
												LIVE,
												or(
													attributeIs('validity', NULL),
													attributeInRangeNow('validity')
												)
											),
											attributeEquals('status', 'ACTIVE')
										)
									)
								)
							),
							referenceContentWithAttributes(
								EXISTING,
								'productSetItems',
								filterBy(
									entityHaving(
										and(
											inScope(
												LIVE,
												or(
													attributeIs('validity', NULL),
													attributeInRangeNow('validity')
												)
											),
											attributeEquals('status', 'ACTIVE')
										)
									)
								),
								entityFetch(
									attributeContentAll()
								)
							),
							referenceContentWithAttributes(
								EXISTING,
								'stocks',
								filterBy(
									entityHaving(
										and(
											inScope(
												LIVE,
												or(
													attributeIs('validity', NULL),
													attributeInRangeNow('validity')
												)
											),
											attributeEquals('status', 'ACTIVE')
										)
									)
								),
								entityFetch(
									attributeContentAll()
								)
							),
							referenceContentWithAttributes(
								EXISTING,
								'tags',
								entityFetch(
									attributeContentAll()
								)
							),
							referenceContentWithAttributes(
								EXISTING,
								'parameterValues',
								filterBy(
									entityHaving(
										and(
											or(
												attributeIs('validity', NULL),
												attributeInRangeNow('validity')
											),
											attributeEquals('status', 'ACTIVE'),
											referenceHaving(
												'parameter',
												entityHaving(
													and(
														or(
															attributeIs('validity', NULL),
															attributeInRangeNow('validity')
														),
														attributeEquals('status', 'ACTIVE')
													)
												)
											)
										)
									)
								),
								entityFetch(
									attributeContentAll()
								),
								entityGroupFetch(
									attributeContentAll()
								)
							)
						)
					)
				""");
		final Require expectedConstraint = require(
			page(1, 20),
			entityFetch(
				attributeContentAll(),
				priceContentRespectingFilter("reference", "basic"),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"master",
					filterBy(
						entityHaving(
							and(
								inScope(
									Scope.LIVE,
									or(
										attributeIs("validity", NULL),
										attributeInRangeNow("validity")
									)
								),
								attributeEquals("status", "ACTIVE")
							)
						)
					)
				),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"bundles",
					filterBy(
						entityHaving(
							and(
								inScope(
									Scope.LIVE,
									or(
										attributeIs("validity", NULL),
										attributeInRangeNow("validity")
									)
								),
								attributeEquals("status", "ACTIVE")
							)
						)
					)
				),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"productSetItems",
					filterBy(
						entityHaving(
							and(
								inScope(
									Scope.LIVE,
									or(
										attributeIs("validity", NULL),
										attributeInRangeNow("validity")
									)
								),
								attributeEquals("status", "ACTIVE")
							)
						)
					),
					entityFetch(
						attributeContentAll()
					)
				),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"stocks",
					filterBy(
						entityHaving(
							and(
								inScope(
									Scope.LIVE,
									or(
										attributeIs("validity", NULL),
										attributeInRangeNow("validity")
									)
								),
								attributeEquals("status", "ACTIVE")
							)
						)
					),
					entityFetch(
						attributeContentAll()
					)
				),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"tags",
					entityFetch(
						attributeContentAll()
					)
				),
				referenceContentWithAttributes(
					ManagedReferencesBehaviour.EXISTING,
					"parameterValues",
					filterBy(
						entityHaving(
							and(
								or(
									attributeIs("validity", NULL),
									attributeInRangeNow("validity")
								),
								attributeEquals("status", "ACTIVE"),
								referenceHaving(
									"parameter",
									entityHaving(
										and(
											or(
												attributeIs("validity", NULL),
												attributeInRangeNow("validity")
											),
											attributeEquals("status", "ACTIVE")
										)
									)
								)
							)
						)
					),
					entityFetch(
						attributeContentAll()
					),
					entityGroupFetch(
						attributeContentAll()
					)
				)
			)
		);
		assertEquals(
			expectedConstraint,
			parsedConstraint
		);
	}

	/**
	 * Exercises the ambiguous leading value and the optional trailing reference requirement.
	 */
	@Nested
	@DisplayName("Reference content argument dispatch")
	class ReferenceContentArguments {

		/**
		 * Checks the name-only overloads and the Java varargs overload for multiple reference names.
		 */
		@Test
		@DisplayName("Resolves scalar reference names and managed-references behaviour")
		void shouldResolveReferenceNamesWhenBehaviourIsOptional() {
			assertAll(
				() -> assertEquals(
					referenceContent("brand"), parseRequireConstraintUnsafe("referenceContent('brand')")
				),
				() -> assertEquals(referenceContent("brand"), parseRequireConstraint("referenceContent(?)", "brand")),
				() -> assertEquals(
					referenceContent("brand", "category"),
					parseRequireConstraintUnsafe("referenceContent('brand', 'category')")
				),
				() -> assertEquals(
					referenceContent("brand", "category"),
					parseRequireConstraint("referenceContent(?, ?)", "brand", "category")
				),
				() -> assertEquals(
					referenceContent(ManagedReferencesBehaviour.EXISTING, "brand"),
					parseRequireConstraintUnsafe("referenceContent(EXISTING, 'brand')")
				),
				() -> assertEquals(
					referenceContent(ManagedReferencesBehaviour.EXISTING, "brand"),
					parseRequireConstraint("referenceContent(?, ?)", ManagedReferencesBehaviour.EXISTING, "brand")
				)
			);
		}

		/**
		 * Checks the factory overload selected when the values after the reference name are attribute names.
		 */
		@Test
		@DisplayName("Uses trailing scalar values as attribute names")
		void shouldFetchNamedAttributesWhenArgumentsAreStrings() {
			assertAll(
				() -> assertEquals(
					referenceContentWithAttributes("brand"),
					parseRequireConstraintUnsafe("referenceContentWithAttributes('brand')")
				),
				() -> assertEquals(
					referenceContentWithAttributes("brand"),
					parseRequireConstraint("referenceContentWithAttributes(?)", "brand")
				),
				() -> assertEquals(
					referenceContentWithAttributes("brand", "code"),
					parseRequireConstraintUnsafe("referenceContentWithAttributes('brand', 'code')")
				),
				() -> assertEquals(
					referenceContentWithAttributes("brand", "code", "priority"),
					parseRequireConstraintUnsafe("referenceContentWithAttributes('brand', 'code', 'priority')")
				),
				() -> assertEquals(
					referenceContentWithAttributes("brand", "code", "priority"),
					parseRequireConstraint("referenceContentWithAttributes(?, ?, ?)", "brand", "code", "priority")
				),
				() -> assertEquals(
					referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "brand"),
					parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'brand')")
				),
				() -> assertEquals(
					referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "brand"),
					parseRequireConstraint(
						"referenceContentWithAttributes(?, ?)", ManagedReferencesBehaviour.EXISTING, "brand"
					)
				),
				() -> assertEquals(
					referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "brand", "code", "priority"),
					parseRequireConstraintUnsafe(
						"referenceContentWithAttributes(EXISTING, 'brand', 'code', 'priority')"
					)
				),
				() -> assertEquals(
					referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "brand", "code", "priority"),
					parseRequireConstraint(
						"referenceContentWithAttributes(?, ?, ?, ?)",
						ManagedReferencesBehaviour.EXISTING, "brand", "code", "priority"
					)
				)
			);
		}

		/**
		 * Checks that multi-reference fetches keep both names and the positional child.
		 */
		@Test
		@DisplayName("Fetches multiple named references with a child")
		void shouldFetchMultipleReferencesWhenNamesPrecedeFetch() {
			final ReferenceContent expected = referenceContent(
				new String[]{"brand", "category"}, entityFetch(attributeContent("code"))
			);
			assertAll(
				() -> assertEquals(
					expected,
					parseRequireConstraintUnsafe(
						"referenceContent('brand', 'category', entityFetch(attributeContent('code')))"
					)
				),
				() -> assertEquals(
					expected, parseRequireConstraint(
						"referenceContent(?, ?, entityFetch(attributeContent(?)))", "brand", "category", "code"
					)
				)
			);
		}

		/**
		 * Checks whole-list arguments in the attribute-name position, with or without a behaviour.
		 */
		@Test
		@DisplayName("Accepts a whole list of reference attribute names")
		void shouldFetchNamedAttributesWhenParameterSuppliesList() {
			assertAll(
				() -> assertEquals(
					referenceContentWithAttributes("brand", "code", "priority"),
					parseRequireConstraint("referenceContentWithAttributes(?, ?)", "brand", List.of("code", "priority"))
				),
				() -> assertEquals(
					referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "brand", "code", "priority"),
					parseRequireConstraint(
						"referenceContentWithAttributes(?, ?, ?)",
						ManagedReferencesBehaviour.EXISTING, "brand", new String[]{"code", "priority"}
					)
				),
				() -> assertThrows(
					EvitaSyntaxException.class,
					() -> parseRequireConstraint(
						"referenceContentWithAttributes(?, ?, ?)", "brand", "code", List.of("priority")
					)
				)
			);
		}

		/**
		 * Checks the binding of a sibling requirement after two scalar values in the reference requirement.
		 */
		@Test
		@DisplayName("Keeps outer page parameters after the reference attribute name")
		void shouldBindOuterPageWhenReferenceAttributeNameIsPositional() {
			assertEquals(
				require(entityFetch(referenceContentWithAttributes("brand", "code")), page(1, 20)),
				parseRequireConstraint(
					"require(entityFetch(referenceContentWithAttributes(?, ?)), page(?, ?))",
					"brand", "code", 1, 20
				)
			);
		}

		/**
		 * Checks the plain reference alternatives that follow the leading values with filter or order children.
		 *
		 * @param children children of the plain reference requirement
		 */
		@ParameterizedTest
		@DisplayName("Rejects a second reference name before filter or order children")
		@ValueSource(strings = {
			"filterBy(attributeEquals('code', 'some'))",
			"filterBy(attributeEquals('code', 'some')), entityFetch(), entityGroupFetch()",
			"orderBy(random())",
			"orderBy(random()), entityFetch(), entityGroupFetch()",
			"filterBy(attributeEquals('code', 'some')), orderBy(random())",
			"filterBy(attributeEquals('code', 'some')), orderBy(random()), entityFetch(), entityGroupFetch()"
		})
		void shouldRejectSecondReferenceNameWhenFilterOrOrderFollows(@Nonnull String children) {
			assertAll(
				() -> assertThrows(
					EvitaSyntaxException.class,
					() -> parseRequireConstraintUnsafe("referenceContent('brand', 'category', " + children + ")")
				),
				() -> assertThrows(
					EvitaSyntaxException.class,
					() -> DefaultQueryParser.getInstance().parseQuery(
						"query(collection(?), require(entityFetch(referenceContent(?, ?, "
							+ children.replace("'code', 'some'", "?, ?") + "))))",
						children.startsWith("filterBy")
							? List.of("product", "brand", "category", "code", "some")
							: List.of("product", "brand", "category")
					)
				)
			);
		}

		/**
		 * Checks that an extra scalar before a child is rejected in every with-attributes alternative.
		 *
		 * @param children children of the reference requirement
		 */
		@ParameterizedTest
		@DisplayName("Rejects an attribute name before a child requirement")
		@ValueSource(strings = {
			"entityFetch()",
			"entityFetch(), entityGroupFetch()",
			"attributeContentAll(), entityFetch(), entityGroupFetch()",
			"filterBy(entityPrimaryKeyInSet(1))",
			"filterBy(entityPrimaryKeyInSet(1)), entityFetch(), entityGroupFetch()",
			"filterBy(entityPrimaryKeyInSet(1)), attributeContentAll(), entityFetch(), entityGroupFetch()",
			"orderBy(random())",
			"orderBy(random()), entityFetch(), entityGroupFetch()",
			"orderBy(random()), attributeContentAll(), entityFetch(), entityGroupFetch()",
			"filterBy(entityPrimaryKeyInSet(1)), orderBy(random())",
			"filterBy(entityPrimaryKeyInSet(1)), orderBy(random()), entityFetch(), entityGroupFetch()",
			"filterBy(entityPrimaryKeyInSet(1)), orderBy(random()), "
				+ "attributeContentAll(), entityFetch(), entityGroupFetch()"
		})
		void shouldRejectAttributeNameWhenChildFollows(@Nonnull String children) {
			final boolean hasFilter = children.startsWith("filterBy");
			assertAll(
				() -> assertThrows(
					EvitaSyntaxException.class,
					() -> parseRequireConstraintUnsafe(
						"referenceContentWithAttributes('brand', 'code', " + children + ")"
					)
				),
				() -> assertThrows(
					EvitaSyntaxException.class,
					() -> parseRequireConstraint(
						"referenceContentWithAttributes(?, ?, " + children.replace("Set(1)", "Set(?)") + ")",
						hasFilter ? new Object[]{"brand", "code", 1} : new Object[]{"brand", "code"}
					)
				)
			);
		}

		/**
		 * Checks all alternatives that allow a trailing chunk after an entity and a group fetch.
		 *
		 * @param referenceStart reference constraint and leading arguments before the fetches
		 */
		@ParameterizedTest
		@DisplayName("Rejects a trailing requirement after page or strip")
		@ValueSource(strings = {
			"referenceContent('brand', ",
			"referenceContent('brand', filterBy(entityPrimaryKeyInSet(1)), ",
			"referenceContent('brand', orderBy(random()), ",
			"referenceContent('brand', filterBy(entityPrimaryKeyInSet(1)), orderBy(random()), ",
			"referenceContentAllWithAttributes(attributeContentAll(), ",
			"referenceContentWithAttributes('brand', attributeContentAll(), ",
			"referenceContentWithAttributes('brand', filterBy(entityPrimaryKeyInSet(1)), attributeContentAll(), ",
			"referenceContentWithAttributes('brand', orderBy(random()), attributeContentAll(), ",
			"referenceContentWithAttributes('brand', filterBy(entityPrimaryKeyInSet(1)), orderBy(random()), "
				+ "attributeContentAll(), "
		})
		void shouldRejectTrailingRequirementWhenPagingComesFirst(@Nonnull String referenceStart) {
			final List<Object> arguments = new ArrayList<>();
			if (referenceStart.contains("'brand'")) {
				arguments.add("brand");
			}
			if (referenceStart.contains("Set(1)")) {
				arguments.add(1);
			}
			arguments.addAll(List.of(1, 5, "name", 2, 20));
			final String positionalStart = referenceStart.replace("'brand'", "?").replace("Set(1)", "Set(?)");
			final String literal = referenceStart
				+ "entityFetch(), page(1, 5), entityGroupFetch(attributeContent('name')))";
			final String positional = "require(entityFetch(" + positionalStart
				+ "entityFetch(), strip(?, ?), entityGroupFetch(attributeContent(?)))), page(?, ?))";

			assertAll(
				() -> {
					final EvitaSyntaxException exception = assertThrows(
						EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe(literal)
					);
					assertEquals(literal.indexOf("entityGroupFetch") + 1, exception.getCharPositionInLine());
					assertTrue(exception.getReason().contains("after paging constraint `page`"));
				},
				() -> {
					final EvitaSyntaxException exception = assertThrows(
						EvitaSyntaxException.class, () -> parseRequireConstraint(positional, arguments.toArray())
					);
					assertEquals(positional.indexOf("entityGroupFetch") + 1, exception.getCharPositionInLine());
					assertTrue(exception.getReason().contains("after paging constraint `strip`"));
				}
			);
		}

		/**
		 * Checks ordered fetches followed by paging, including a group fetch without an entity fetch.
		 */
		@Test
		@DisplayName("Accepts paging as the final child after compatible fetches")
		void shouldParsePagingWhenItFollowsCompatibleFetches() {
			assertAll(
				() -> assertEquals(
					referenceContent("brand", filterBy(entityPrimaryKeyInSet(1)), entityGroupFetch(), page(2, 5)),
					parseRequireConstraint(
						"referenceContent(?, filterBy(entityPrimaryKeyInSet(?)), entityGroupFetch(), page(?, ?))",
						"brand", 1, 2, 5
					)
				),
				() -> assertEquals(
					referenceContentWithAttributes("brand", entityFetch(), entityGroupFetch(), strip(2, 5)),
					parseRequireConstraintUnsafe(
						"referenceContentWithAttributes('brand', entityFetch(), entityGroupFetch(), strip(2, 5))"
					)
				)
			);
		}

		/**
		 * Checks that two visits to valid child types cannot silently discard an invalid pair.
		 *
		 * @param referenceNames leading reference names, if required by the reference constraint
		 */
		@ParameterizedTest
		@DisplayName("Rejects a second fetch of the same type")
		@ValueSource(strings = {"referenceContentAll(", "referenceContent('brand', 'category', "})
		void shouldRejectDuplicateFetchWhenBothChildrenArePresent(@Nonnull String referenceNames) {
			final String query = referenceNames + "entityFetch(), entityFetch(attributeContent('code')))";
			final EvitaSyntaxException exception = assertThrows(
				EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe(query)
			);
			assertEquals(query.lastIndexOf("entityFetch") + 1, exception.getCharPositionInLine());
		}
	}

	@Test
	void shouldParseReferenceContentConstraintWithExistingBehaviour() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a')");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a"), constraint1);

		final RequireConstraint constraint1a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', attributeContent('order'))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING, "a",
				attributeContent("order")
			),
			constraint1a
		);

		final RequireConstraint constraint1b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a')");
		assertEquals(referenceContentWithAttributes(ManagedReferencesBehaviour.EXISTING, "a"), constraint1b);

		final RequireConstraint constraint1c = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING)");
		assertEquals(referenceContentAllWithAttributes(ManagedReferencesBehaviour.EXISTING), constraint1c);

		final RequireConstraint constraint1d = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, attributeContent('a'))");
		assertEquals(referenceContentAllWithAttributes(ManagedReferencesBehaviour.EXISTING, attributeContent("a")), constraint1d);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a','b','c')");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b", "c"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("referenceContent (  EXISTING,   'a' , 'b'  , 'c' )");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b", "c"), constraint3);

		final RequireConstraint constraint6 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'BRAND', 'CATEGORY','stock')");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "BRAND", "CATEGORY", "stock"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll())
			),
			constraint7
		);

		final RequireConstraint constraint8 = parseRequireConstraint("referenceContent(?, ?)", ManagedReferencesBehaviour.EXISTING, "a");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("referenceContent(@mrb, @et)", Map.of("mrb", ManagedReferencesBehaviour.EXISTING, "et", "a"));
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("referenceContent(?, ?)", ManagedReferencesBehaviour.EXISTING, List.of("a", "b"));
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("referenceContent(@mrb, @et)", Map.of("mrb", ManagedReferencesBehaviour.EXISTING, "et", List.of("a", "b")));
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraint("referenceContent(?,?,?)", ManagedReferencesBehaviour.EXISTING, "a", "b");
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b"), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("referenceContent(@mrb,@et1,@et2)", Map.of("mrb", ManagedReferencesBehaviour.EXISTING, "et1", "a", "et2", "b"));
		assertEquals(referenceContent(ManagedReferencesBehaviour.EXISTING, "a", "b"), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"referenceContent(?, ?,filterBy(attributeEquals(?,?)),entityFetch(attributeContent(?)))",
			ManagedReferencesBehaviour.EXISTING,
			"a",
			"code",
			"some",
			"code"
		);
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING, "a",
				filterBy(attributeEquals("code", "some")),
				entityFetch(attributeContent("code"))
			),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraintUnsafe("referenceContentAll(EXISTING)");
		assertEquals(referenceContentAll(ManagedReferencesBehaviour.EXISTING), constraint15);

		final RequireConstraint constraint16 = parseRequireConstraintUnsafe("referenceContentAll ( EXISTING )");
		assertEquals(referenceContentAll(ManagedReferencesBehaviour.EXISTING), constraint16);

		final RequireConstraint constraint17 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				entityFetch(attributeContentAll())
			),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', 'b', entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				new String[] {"a", "b"},
				entityFetch(attributeContentAll())
			),
			constraint18
		);

		final RequireConstraint constraint19 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', 'b', entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				new String[] {"a", "b"},
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint19
		);

		final RequireConstraint constraint20 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', 'b', entityGroupFetch())");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				new String[] {"a", "b"},
				entityGroupFetch()
			),
			constraint20
		);

		final RequireConstraint constraint21 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21
		);

		final RequireConstraint constraint21a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), attributeContent('order'), entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21a
		);

		final RequireConstraint constraint21b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21b
		);

		final RequireConstraint constraint21c = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21c
		);

		final RequireConstraint constraint21d = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, attributeContent('a'), entityFetch(attributeContentAll()), entityGroupFetch())");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				attributeContent("a"),
				entityFetch(attributeContentAll()),
				entityGroupFetch()
			),
			constraint21d
		);

		final RequireConstraint constraint22 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityGroupFetch(attributeContentAll())
			),
			constraint22
		);

		final RequireConstraint constraint22a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), attributeContent('order'), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				attributeContent("order"),
				entityGroupFetch(attributeContentAll())
			),
			constraint22a
		);

		final RequireConstraint constraint22b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEqualsTrue("code")),
				entityGroupFetch(attributeContentAll())
			),
			constraint22b
		);

		final RequireConstraint constraint22c = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch(attributeContentAll())
			),
			constraint22c
		);

		final RequireConstraint constraint22d = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, attributeContent('a'), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				attributeContent("a"),
				entityGroupFetch(attributeContentAll())
			),
			constraint22d
		);

		final RequireConstraint constraint23 = parseRequireConstraintUnsafe("referenceContentAll(EXISTING, entityFetch(priceContentRespectingFilter()), entityGroupFetch(attributeContentAll()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				entityFetch(priceContentRespectingFilter()),
				entityGroupFetch(attributeContentAll())
			),
			constraint23
		);

		final RequireConstraint constraint24 = parseRequireConstraintUnsafe("referenceContentAll(EXISTING, entityFetch(priceContentRespectingFilter()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				entityFetch(priceContentRespectingFilter())
			),
			constraint24
		);

		final RequireConstraint constraint25 = parseRequireConstraintUnsafe("referenceContentAll(EXISTING, entityGroupFetch(priceContentRespectingFilter()))");
		assertEquals(
			QueryConstraints.referenceContentAll(
				ManagedReferencesBehaviour.EXISTING,
				entityGroupFetch(priceContentRespectingFilter())
			),
			constraint25
		);

		final RequireConstraint constraint26 = parseRequireConstraint(
			"referenceContent(?,?,filterBy(attributeEquals(?,?)),entityFetch(attributeContent(?)),entityGroupFetch(attributeContent(?)))",
			ManagedReferencesBehaviour.EXISTING,
			"a",
			"code",
			"some",
			"code",
			"name"
		);
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", "some")),
				entityFetch(attributeContent("code")),
				entityGroupFetch(attributeContent("name"))
			),
			constraint26
		);

		final RequireConstraint constraint27 = parseRequireConstraint("referenceContent(?, ?, entityFetch(attributeContent(?)))", ManagedReferencesBehaviour.EXISTING, "a", "b");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				entityFetch(attributeContent("b"))
			),
			constraint27
		);

		final RequireConstraint constraint28 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint28
		);

		final RequireConstraint constraint28a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', orderBy(attributeNatural('code')), attributeContent('order'), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll())
			),
			constraint28a
		);

		final RequireConstraint constraint28b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint28b
		);

		final RequireConstraint constraint28c = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				entityFetch(attributeContentAll())
			),
			constraint28c
		);

		final RequireConstraint constraint28d = parseRequireConstraintUnsafe("referenceContentAllWithAttributes(EXISTING, attributeContent('a'), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentAllWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				attributeContent("a"),
				entityFetch(attributeContentAll())
			),
			constraint28d
		);

		final RequireConstraint constraint29 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint29
		);

		final RequireConstraint constraint29a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')), attributeContent('order'), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				attributeContent("order"),
				entityFetch(attributeContentAll())
			),
			constraint29a
		);

		final RequireConstraint constraint29b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')), entityFetch(attributeContentAll()))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				entityFetch(attributeContentAll())
			),
			constraint29b
		);

		final RequireConstraint constraint30 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code"))
			),
			constraint30
		);

		final RequireConstraint constraint30a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')), attributeContent('order'))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code")),
				attributeContent("order")
			),
			constraint30a
		);

		final RequireConstraint constraint30b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', filterBy(attributeEqualsTrue('code')), orderBy(attributeNatural('code')))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				filterBy(attributeEquals("code", true)),
				orderBy(attributeNatural("code"))
			),
			constraint30b
		);

		final RequireConstraint constraint31 = parseRequireConstraintUnsafe("referenceContent(EXISTING, 'a', orderBy(attributeNatural('code')))");
		assertEquals(
			referenceContent(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code"))
			),
			constraint31
		);

		final RequireConstraint constraint31a = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', orderBy(attributeNatural('code')), attributeContent('order'))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code")),
				attributeContent("order")
			),
			constraint31a
		);

		final RequireConstraint constraint31b = parseRequireConstraintUnsafe("referenceContentWithAttributes(EXISTING, 'a', orderBy(attributeNatural('code')))");
		assertEquals(
			referenceContentWithAttributes(
				ManagedReferencesBehaviour.EXISTING,
				"a",
				orderBy(attributeNatural("code"))
			),
			constraint31b
		);
	}

	@Test
	void shouldNotParseReferenceContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(attributeContentAll(),'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent('a',filterBy(entityPrimaryKeyInSet(1)),filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(attributeContentAll(),filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(attributeNatural('a',ASC))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent('a', 'b', filterBy(entityPrimaryKeyInSet(1)), entityFetch(attributeContentAll()))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(filterBy(entityPrimaryKeyInSet(1)), entityFetch(attributeContentAll()))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent('a', attributeContentAll())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(entityFetch(),entityFetch())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceContent(entityGroupFetch(),entityFetch)"));
	}

	@Test
	void shouldParseHierarchyContentConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("hierarchyContent()");
		assertEquals(hierarchyContent(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("hierarchyContent(stopAt(distance(1)))");
		assertEquals(hierarchyContent(stopAt(distance(1))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("hierarchyContent(entityFetch(attributeContent('code')))");
		assertEquals(hierarchyContent(entityFetch(attributeContent("code"))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("hierarchyContent(stopAt(distance(1)), entityFetch(attributeContent('code')))");
		assertEquals(
			hierarchyContent(
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint4
		);

		final RequireConstraint constraint5 = parseRequireConstraint("hierarchyContent(stopAt(distance(?)))", 1);
		assertEquals(hierarchyContent(stopAt(distance(1))), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"hierarchyContent(stopAt(distance(@dist)))",
			Map.of("dist", 1)
		);
		assertEquals(hierarchyContent(stopAt(distance(1))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("hierarchyContent(entityFetch(attributeContent(?)))", "code");
		assertEquals(hierarchyContent(entityFetch(attributeContent("code"))), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"hierarchyContent(entityFetch(attributeContent(@name)))",
			Map.of("name", "code")
		);
		assertEquals(hierarchyContent(entityFetch(attributeContent("code"))), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"hierarchyContent(stopAt(distance(?)), entityFetch(attributeContent(?)))",
			1, "code"
		);
		assertEquals(
			hierarchyContent(
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint9
		);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"hierarchyContent(stopAt(distance(@dist)), entityFetch(attributeContent(@name)))",
			Map.of("dist", 1, "name", "code")
		);
		assertEquals(
			hierarchyContent(
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint10
		);
	}

	@Test
	void shouldParseHierarchyContentConstraintWithParentsBehaviour() {
		// the behaviour may stand alone - `emptyArgs` does not match a single value token
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("hierarchyContent(COMPLETE)");
		assertEquals(hierarchyContent(HierarchyParentsBehaviour.COMPLETE), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("hierarchyContent(MATCHING)");
		assertEquals(hierarchyContent(HierarchyParentsBehaviour.MATCHING), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("hierarchyContent(COMPLETE, stopAt(distance(1)))");
		assertEquals(hierarchyContent(HierarchyParentsBehaviour.COMPLETE, stopAt(distance(1))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe(
			"hierarchyContent(COMPLETE, entityFetch(attributeContent('code')))"
		);
		assertEquals(
			hierarchyContent(HierarchyParentsBehaviour.COMPLETE, entityFetch(attributeContent("code"))),
			constraint4
		);

		final RequireConstraint constraint5 = parseRequireConstraintUnsafe(
			"hierarchyContent(MATCHING, stopAt(distance(1)), entityFetch(attributeContent('code')))"
		);
		assertEquals(
			hierarchyContent(
				HierarchyParentsBehaviour.MATCHING,
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint5
		);

		final RequireConstraint constraint6 = parseRequireConstraintUnsafe(
			"hierarchyContent(COMPLETE, stopAt(distance(1)), entityFetch(attributeContent('code')))"
		);
		assertEquals(
			hierarchyContent(
				HierarchyParentsBehaviour.COMPLETE,
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint6
		);

		// the behaviour may also arrive as a positional or named parameter
		final RequireConstraint constraint7 = parseRequireConstraint(
			"hierarchyContent(?, entityFetch(attributeContent(?)))",
			HierarchyParentsBehaviour.COMPLETE, "code"
		);
		assertEquals(
			hierarchyContent(HierarchyParentsBehaviour.COMPLETE, entityFetch(attributeContent("code"))),
			constraint7
		);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"hierarchyContent(@behaviour, stopAt(distance(@dist)), entityFetch(attributeContent(@name)))",
			Map.of("behaviour", HierarchyParentsBehaviour.COMPLETE, "dist", 1, "name", "code")
		);
		assertEquals(
			hierarchyContent(
				HierarchyParentsBehaviour.COMPLETE,
				stopAt(distance(1)),
				entityFetch(attributeContent("code"))
			),
			constraint8
		);

		// every row above bounds the walk with `stopAt(distance(...))`, so the grammar alternative where a
		// leading value token is followed by a child carrying a nested `filterBy` is exercised only here
		final RequireConstraint constraint9 = parseRequireConstraintUnsafe(
			"hierarchyContent(COMPLETE, stopAt(node(filterBy(entityPrimaryKeyInSet(1)))), " +
				"entityFetch(attributeContent('code')))"
		);
		assertEquals(
			hierarchyContent(
				HierarchyParentsBehaviour.COMPLETE,
				stopAt(node(filterBy(entityPrimaryKeyInSet(1)))),
				entityFetch(attributeContent("code"))
			),
			constraint9
		);
	}

	@Test
	void shouldParseToStringOutputOfHierarchyContentConstraintBack() {
		// the default behaviour is hidden from `toString`, an explicit non-default one is printed and must parse back
		final HierarchyContent matching = hierarchyContent(
			HierarchyParentsBehaviour.MATCHING, stopAt(distance(1)), entityFetch(attributeContent("code"))
		);
		assertEquals("hierarchyContent(stopAt(distance(1)),entityFetch(attributeContent('code')))", matching.toString());
		assertEquals(matching, parseRequireConstraintUnsafe(matching.toString()));

		final HierarchyContent complete = hierarchyContent(
			HierarchyParentsBehaviour.COMPLETE, stopAt(distance(1)), entityFetch(attributeContent("code"))
		);
		assertEquals(
			"hierarchyContent(COMPLETE,stopAt(distance(1)),entityFetch(attributeContent('code')))",
			complete.toString()
		);
		assertEquals(complete, parseRequireConstraintUnsafe(complete.toString()));

		final HierarchyContent completeAlone = hierarchyContent(HierarchyParentsBehaviour.COMPLETE);
		assertEquals("hierarchyContent(COMPLETE)", completeAlone.toString());
		assertEquals(completeAlone, parseRequireConstraintUnsafe(completeAlone.toString()));
	}

	@Test
	void shouldNotParseHierarchyContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("hierarchyContent"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("hierarchyContent(stopAt(distance(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyContent(attributeContent('code'))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyContent(entityFetch(attributeContent('code')), stopAt(distance(1)))"));
		assertThrows(
			EvitaSyntaxException.class,
			() -> parseRequireConstraintUnsafe("hierarchyContent(stopAt(distance(1)), COMPLETE)")
		);
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyContent(COMPLETE, MATCHING)"));
		// the token is routed through a value visitor restricted to the behaviour enum, so a literal that names
		// no constant of it must be refused rather than silently resolving to the default
		assertThrows(
			EvitaSyntaxException.class,
			() -> parseRequireConstraintUnsafe("hierarchyContent(NOT_A_BEHAVIOUR)")
		);
	}

	@Test
	void shouldParsePriceTypeConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("priceType(WITH_TAX)");
		assertEquals(priceType(WITH_TAX), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("priceType(   WITHOUT_TAX )");
		assertEquals(priceType(QueryPriceMode.WITHOUT_TAX), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("priceType(?)", WITH_TAX);
		assertEquals(priceType(WITH_TAX), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("priceType(@mode)", Map.of("mode", WITH_TAX));
		assertEquals(priceType(WITH_TAX), constraint4);
	}

	@Test
	void shouldNotParsePriceTypeConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceType(WITH_TAX)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceType(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceType(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceType"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceType()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceType('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceType(WITH_TAX,WITH_TAX)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceType(TAX)"));
	}

	@Test
	void shouldParseDefaultAccompanyingPriceConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists('A')");
		assertEquals(defaultAccompanyingPriceLists("A"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists('A','B','C','E')");
		assertEquals(defaultAccompanyingPriceLists("A", "B", "C", "E"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists ( 'A' ,  'B' , 'C' , 'D' )");
		assertEquals(defaultAccompanyingPriceLists("A", "B", "C", "D"), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists('basic')");
		assertEquals(defaultAccompanyingPriceLists("basic"), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists('basic','reference')");
		assertEquals(defaultAccompanyingPriceLists("basic", "reference"), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraintUnsafe("defaultAccompanyingPriceLists ( 'basic' ,  'reference' , 'action' )");
		assertEquals(defaultAccompanyingPriceLists("basic", "reference", "action"), constraint6);

		final RequireConstraint constraint8 = parseRequireConstraint("defaultAccompanyingPriceLists(?)", "basic");
		assertEquals(defaultAccompanyingPriceLists("basic"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("defaultAccompanyingPriceLists(@pl)", Map.of("pl", "basic"));
		assertEquals(defaultAccompanyingPriceLists("basic"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("defaultAccompanyingPriceLists(?)", List.of("basic", "vip"));
		assertEquals(defaultAccompanyingPriceLists("basic", "vip"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("defaultAccompanyingPriceLists(@pl)", Map.of("pl", List.of("basic", "vip")));
		assertEquals(defaultAccompanyingPriceLists("basic", "vip"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraint("defaultAccompanyingPriceLists(?,?)", "basic", "vip");
		assertEquals(defaultAccompanyingPriceLists("basic", "vip"), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("defaultAccompanyingPriceLists(@pl1,@pl2)", Map.of("pl1", "basic", "pl2", "vip"));
		assertEquals(defaultAccompanyingPriceLists("basic", "vip"), constraint13);
	}

	@Test
	void shouldNotParseDefaultAccompanyingPriceConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("defaultAccompanyingPriceLists('basic')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("defaultAccompanyingPriceLists(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("defaultAccompanyingPriceLists(@a)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("defaultAccompanyingPriceLists"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("defaultAccompanyingPriceLists()"));
	}

	@Test
	void shouldParseAccompanyingPriceContentDefaultConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("accompanyingPriceContentDefault()");
		assertEquals(accompanyingPriceContentDefault(), constraint1);
	}

	@Test
	void shouldNotParseAccompanyingPriceContentDefaultConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContentDefault"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContentDefault(123)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContentDefault('myCalculatedPrice',123)"));
	}

	@Test
	void shouldParseAccompanyingPriceContentConstraint() {
		// Test the first variant: accompanyingPriceContent("myCalculatedPrice", "reference", "basic")
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("accompanyingPriceContent('myCalculatedPrice','reference','basic')");
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference", "basic"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("accompanyingPriceContent('myCalculatedPrice','reference')");
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("accompanyingPriceContent ( 'myCalculatedPrice' ,  'reference' , 'basic' )");
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference", "basic"), constraint3);

		// Test with parameterized arguments
		final RequireConstraint constraint4 = parseRequireConstraint("accompanyingPriceContent(?,?)", "myCalculatedPrice", "reference");
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference"), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("accompanyingPriceContent(@name,@priceList)", Map.of("name", "myCalculatedPrice", "priceList", "reference"));
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference"), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("accompanyingPriceContent(?,?)", "myCalculatedPrice", List.of("reference", "basic"));
		assertEquals(accompanyingPriceContent("myCalculatedPrice", "reference", "basic"), constraint6);

		// Test the second variant: accompanyingPriceContent("myCalculatedPrice")
		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("accompanyingPriceContent('myCalculatedPrice')");
		assertEquals(accompanyingPriceContent("myCalculatedPrice"), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("accompanyingPriceContent(?)", "myCalculatedPrice");
		assertEquals(accompanyingPriceContent("myCalculatedPrice"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("accompanyingPriceContent(@name)", Map.of("name", "myCalculatedPrice"));
		assertEquals(accompanyingPriceContent("myCalculatedPrice"), constraint9);
	}

	/**
	 * A list is the whole list only when it is bound to a lone parameter; as one of several separate price lists it is
	 * an item of the wrong type, which is a syntax error rather than an internal error.
	 */
	@Test
	@DisplayName("should refuse a list bound as one of several accompanying price lists")
	void shouldRefuseListBoundAsOneOfSeveralAccompanyingPriceLists() {
		final List<String> list = List.of("vip");
		final String[] array = {"vip"};
		assertAll(
			() -> assertRefusedType(
				list, () -> parseRequireConstraint("defaultAccompanyingPriceLists(?, ?)", list, "basic")
			),
			() -> assertRefusedType(
				array, () -> parseRequireConstraint("priceContentRespectingFilter(?, ?)", "basic", array)
			)
		);
	}

	/**
	 * The name of the accompanying price is a single value, so a list bound to it is a syntax error, like any other
	 * value of a type the position does not allow, rather than an internal error.
	 */
	@Test
	@DisplayName("should refuse a list bound to the accompanying price name")
	void shouldRefuseListBoundToAccompanyingPriceName() {
		final List<String> list = List.of("myCalculatedPrice");
		final String[] array = {"myCalculatedPrice"};
		assertAll(
			() -> assertRefusedType(
				list, () -> parseRequireConstraint("accompanyingPriceContent(?)", list)
			),
			() -> assertRefusedType(
				array,
				() -> parseRequireConstraint(
					"accompanyingPriceContent(?, ?)", array, "basic"
				)
			),
			() -> assertRefusedType(
				list,
				() -> parseRequireConstraint(
					"accompanyingPriceContent(@name, @priceList)",
					Map.of("name", list, "priceList", "basic")
				)
			)
		);
	}

	/**
	 * Checks that parsing fails with a syntax error naming the runtime type of the value its position refuses,
	 * which a grammar or arity error would not name.
	 *
	 * @param refusedValue the bound value whose type the position does not allow
	 * @param parsing the parser call that binds the value
	 */
	private static void assertRefusedType(@Nonnull Object refusedValue, @Nonnull Executable parsing) {
		final EvitaSyntaxException error = assertThrows(EvitaSyntaxException.class, parsing);
		assertTrue(error.getMessage().contains(refusedValue.getClass().getTypeName()), error::getMessage);
	}

	@Test
	void shouldNotParseAccompanyingPriceContentConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("accompanyingPriceContent('myCalculatedPrice')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("accompanyingPriceContent(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("accompanyingPriceContent(@name)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContent"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContent()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContent(123)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("accompanyingPriceContent('myCalculatedPrice',123)"));
	}

	@Test
	void shouldParseDataInLocalesAllConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("dataInLocalesAll()");
		assertEquals(dataInLocalesAll(), constraint1);
	}

	@Test
	void shouldNotParseDataInLocalesAllConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("dataInLocalesAll('cs')"));
	}

	@Test
	void shouldParseDataInLocalesConstraint() {
		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("dataInLocales('cs')");
		assertEquals(dataInLocales(new Locale("cs")), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("dataInLocales('cs','en-US')");
		assertEquals(dataInLocales(new Locale("cs"), new Locale("en", "US")), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("dataInLocales (   'cs' ,    'en-US' )");
		assertEquals(dataInLocales(new Locale("cs"), new Locale("en", "US")), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("dataInLocales(?)", new Locale("cs"));
		assertEquals(dataInLocales(new Locale("cs")), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("dataInLocales(@loc)", Map.of("loc", new Locale("cs")));
		assertEquals(dataInLocales(new Locale("cs")), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("dataInLocales(?)", List.of(new Locale("cs"), Locale.US));
		assertEquals(dataInLocales(new Locale("cs"), Locale.US), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("dataInLocales(@loc)", Map.of("loc", List.of(new Locale("cs"), Locale.US)));
		assertEquals(dataInLocales(new Locale("cs"), Locale.US), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("dataInLocales(?,?)", new Locale("cs"), Locale.US);
		assertEquals(dataInLocales(new Locale("cs"), Locale.US), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("dataInLocales(@loc1,@loc2)", Map.of("loc1", new Locale("cs"), "loc2", Locale.US));
		assertEquals(dataInLocales(new Locale("cs"), Locale.US), constraint10);
	}

	@Test
	void shouldNotParseDataInLocalesConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("dataInLocales()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("dataInLocales('cs')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("dataInLocales(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("dataInLocales(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("dataInLocales"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("dataInLocales('cs',2)"));
	}

	@Test
	void shouldParseFacetSummaryConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("facetSummary()");
		assertEquals(facetSummary(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("facetSummary (  )");
		assertEquals(facetSummary(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetSummary(COUNTS)");
		assertEquals(facetSummary(COUNTS), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("facetSummary( IMPACT   )");
		assertEquals(facetSummary(IMPACT), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("facetSummary(?)", COUNTS);
		assertEquals(facetSummary(COUNTS), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetSummary(@mode)", Map.of("mode", COUNTS));
		assertEquals(facetSummary(COUNTS), constraint6);

		final RequireConstraint constraint6_5 = parseRequireConstraintUnsafe("facetSummary(entityFetch(  attributeContentAll() ))");
		assertEquals(facetSummary(COUNTS, entityFetch(attributeContent())), constraint6_5);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("facetSummary(IMPACT, entityFetch(  attributeContentAll() ))");
		assertEquals(facetSummary(IMPACT, entityFetch(attributeContent())), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe("facetSummary(IMPACT, entityFetch(  attributeContentAll() ), entityGroupFetch  ( associatedDataContentAll (  ) ) )");
		assertEquals(facetSummary(IMPACT, entityFetch(attributeContent()), entityGroupFetch(associatedDataContentAll())), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe("facetSummary(IMPACT, entityGroupFetch  ( associatedDataContentAll (  ) ) )");
		assertEquals(facetSummary(IMPACT, entityGroupFetch(associatedDataContentAll())), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint10
		);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint11
		);

		final RequireConstraint constraint12 = parseRequireConstraint(
			"facetSummary(?, orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			COUNTS, "e"
		);
		assertEquals(
			facetSummary(COUNTS, null, null, orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint12
		);

		final RequireConstraint constraint13 = parseRequireConstraint(
			"facetSummary(?, filterGroupBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			COUNTS, "c", "d", "e"
		);
		assertEquals(
			facetSummary(COUNTS, null, filterGroupBy(attributeEquals("c", "d")), null, orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint13
		);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()))",
			COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random())),
			constraint15
		);

		final RequireConstraint constraint16 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)))",
			COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d"))),
			constraint16
		);

		final RequireConstraint constraint17 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)))",
			COUNTS, "a", "b"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b"))),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), orderBy(random()))",
			COUNTS, "a", "b"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), orderBy(random())),
			constraint18
		);

		final RequireConstraint constraint19 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)))",
			COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), null, null, orderGroupBy(attributeNatural("e"))),
			constraint19
		);

		final RequireConstraint constraint20 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint20
		);

		final RequireConstraint constraint21 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint21
		);

		final RequireConstraint constraint22 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint22
		);

		final RequireConstraint constraint23 = parseRequireConstraint(
			"facetSummary(?, filterBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterBy(attributeEquals("a", "b")), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint23
		);

		final RequireConstraint constraint24 = parseRequireConstraint(
			"facetSummary(?, filterGroupBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummary(COUNTS, filterGroupBy(attributeEquals("a", "b")), orderBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint24
		);

		final RequireConstraint constraint25 = parseRequireConstraint(
			"facetSummary(entityFetch(attributeContentAll()))"
		);
		assertEquals(
			facetSummary(COUNTS, entityFetch(attributeContentAll())),
			constraint25
		);
	}

	@Test
	void shouldNotParseFacetSummaryConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummary(COUNTS)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummary(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummary(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary(SOMETHING)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary(COUNTS,IMPACT)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary(COUNTS,attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummary(attributeContent())"));
	}

	@Test
	void shouldParseFacetSummaryOfReferenceConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter')");
		assertEquals(facetSummaryOfReference("parameter"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetSummaryOfReference (   'parameter'  )");
		assertEquals(facetSummaryOfReference("parameter"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',COUNTS)");
		assertEquals(facetSummaryOfReference("parameter", COUNTS), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("facetSummaryOfReference(  'parameter' ,   IMPACT   )");
		assertEquals(facetSummaryOfReference("parameter", IMPACT), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("facetSummaryOfReference(?,?)", "parameter", COUNTS);
		assertEquals(facetSummaryOfReference("parameter", COUNTS), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetSummaryOfReference(@ref,@mode)", Map.of("ref", "parameter", "mode", COUNTS));
		assertEquals(facetSummaryOfReference("parameter", COUNTS), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter', IMPACT, entityFetch(  attributeContentAll() ))");
		assertEquals(facetSummaryOfReference("parameter", IMPACT, entityFetch(attributeContent())), constraint7);

		final RequireConstraint constraint7_1 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter', entityFetch(  attributeContentAll() ))");
		assertEquals(facetSummaryOfReference("parameter", COUNTS, entityFetch(attributeContent())), constraint7_1);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter', IMPACT, entityFetch(  attributeContentAll() ), entityGroupFetch  ( associatedDataContentAll (  ) ) )");
		assertEquals(facetSummaryOfReference("parameter", IMPACT, entityFetch(attributeContent()), entityGroupFetch(associatedDataContentAll())), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe("facetSummaryOfReference('parameter', IMPACT,   entityGroupFetch  ( associatedDataContentAll (  ) ) )");
		assertEquals(facetSummaryOfReference("parameter", IMPACT, entityGroupFetch(associatedDataContentAll())), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint10
		);

		final RequireConstraint constraint10_1 = parseRequireConstraint(
			"facetSummaryOfReference(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint10_1
		);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint11
		);

		final RequireConstraint constraint12 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", COUNTS, "e"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, null, null, orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint12
		);

		final RequireConstraint constraint13 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterGroupBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", COUNTS, "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, null, filterGroupBy(attributeEquals("c", "d")), null, orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint13
		);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			"parameter", COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("parameter", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()))",
			"x", COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random())),
			constraint15
		);

		final RequireConstraint constraint16 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)))",
			"x", COUNTS, "a", "b", "c", "d"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d"))),
			constraint16
		);

		final RequireConstraint constraint17 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)))",
			"x", COUNTS, "a", "b"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b"))),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), orderBy(random()))",
			"x", COUNTS, "a", "b"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), orderBy(random())),
			constraint18
		);

		final RequireConstraint constraint19 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)))",
			"x", COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), null, null, orderGroupBy(attributeNatural("e"))),
			constraint19
		);

		final RequireConstraint constraint20 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			"x", COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint20
		);

		final RequireConstraint constraint21 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)))",
			"x", COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e"))),
			constraint21
		);

		final RequireConstraint constraint22 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			"x", COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint22
		);

		final RequireConstraint constraint23 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			"x", COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterBy(attributeEquals("a", "b")), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint23
		);

		final RequireConstraint constraint24 = parseRequireConstraint(
			"facetSummaryOfReference(?, ?, filterGroupBy(attributeEquals(?, ?)), orderBy(attributeNatural(?)), entityFetch(attributeContentAll()))",
			"x", COUNTS, "a", "b", "e"
		);
		assertEquals(
			facetSummaryOfReference("x", COUNTS, filterGroupBy(attributeEquals("a", "b")), orderBy(attributeNatural("e")), entityFetch(attributeContentAll())),
			constraint24
		);
	}

	@Test
	void shouldNotParseFacetSummaryOfReferenceConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummaryOfReference(COUNTS)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummaryOfReference(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummaryOfReference(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetSummaryOfReference('parameter')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',SOMETHING)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',COUNTS,IMPACT)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',COUNTS,attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',COUNTS,attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetSummaryOfReference('parameter',attributeContent())"));
	}

	@Test
	void shouldParseFacetGroupsConjunctionConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(1)))");
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(1,5,6)))");
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetGroupsConjunction (  'a' , filterBy(entityPrimaryKeyInSet( 1 , 5, 6)) )");
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("facetGroupsConjunction(?,filterBy(entityPrimaryKeyInSet(?)))", "a", 1);
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"facetGroupsConjunction(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", 1)
		);
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetGroupsConjunction(?,filterBy(entityPrimaryKeyInSet(?)))", "a", List.of(1, 2));
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"facetGroupsConjunction(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", List.of(1, 2))
		);
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("facetGroupsConjunction(?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", 1, 2);
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"facetGroupsConjunction(@name,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2)
		);
		assertEquals(facetGroupsConjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("facetGroupsConjunction('a')");
		assertEquals(facetGroupsConjunction("a"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraintUnsafe("facetGroupsConjunction('a',  WITH_DIFFERENT_GROUPS)");
		assertEquals(facetGroupsConjunction("a", WITH_DIFFERENT_GROUPS), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("facetGroupsConjunction('a',  WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet( 1 , 5, 6)))");
		assertEquals(facetGroupsConjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("facetGroupsConjunction(?,?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", WITH_DIFFERENT_GROUPS, 1, 2);
		assertEquals(facetGroupsConjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"facetGroupsConjunction(@name,@groupRelation,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2, "groupRelation", WITH_DIFFERENT_GROUPS)
		);
		assertEquals(facetGroupsConjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint14);
	}

	@Test
	void shouldNotParseFacetGroupsConjunctionConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction('a',WITH_DIFFERENT_GROUPS,filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(?)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction(?,?,filterBy(entityPrimaryKeyInSet(?)))",  "a", "b", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsConjunction('a',filterBy(entityPrimaryKeyInSet(@pk)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsConjunction"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsConjunction()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsConjunction('a','b','c')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsConjunction('a',WHATEVER)"));
	}

	@Test
	void shouldParseFacetGroupsDisjunctionConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(1)))");
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(1,5,6)))");
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetGroupsDisjunction (  'a' , filterBy(entityPrimaryKeyInSet( 1 , 5, 6) ))");
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("facetGroupsDisjunction(?,filterBy(entityPrimaryKeyInSet(?)))", "a", 1);
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"facetGroupsDisjunction(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", 1)
		);
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1))), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetGroupsDisjunction(?,filterBy(entityPrimaryKeyInSet(?)))", "a", List.of(1, 2));
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"facetGroupsDisjunction(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", List.of(1, 2))
		);
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("facetGroupsDisjunction(?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", 1, 2);
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"facetGroupsDisjunction(@name,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2)
		);
		assertEquals(facetGroupsDisjunction("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint("facetGroupsDisjunction(?)", "a");
		assertEquals(facetGroupsDisjunction("a"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraintUnsafe("facetGroupsDisjunction('a',  WITH_DIFFERENT_GROUPS)");
		assertEquals(facetGroupsDisjunction("a", WITH_DIFFERENT_GROUPS), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("facetGroupsDisjunction('a',  WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet( 1 , 5, 6)))");
		assertEquals(facetGroupsDisjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("facetGroupsDisjunction(?,?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", WITH_DIFFERENT_GROUPS, 1, 2);
		assertEquals(facetGroupsDisjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"facetGroupsDisjunction(@name,@groupRelation,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2, "groupRelation", WITH_DIFFERENT_GROUPS)
		);
		assertEquals(facetGroupsDisjunction("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint14);
	}

	@Test
	void shouldNotParseFacetGroupsDisjunctionConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',WITH_DIFFERENT_GROUPS,filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(?)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction(?,?,filterBy(entityPrimaryKeyInSet(?)))",  "a", "b", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(@pk)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a','b','c')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsDisjunction('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsDisjunction('a',WHATEVER)"));

	}

	@Test
	void shouldParseFacetGroupsNegationConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(1)))");
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(1,5,6)))");
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetGroupsNegation (  'a' , filterBy(entityPrimaryKeyInSet( 1 , 5, 6) ))");
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("facetGroupsNegation(?,filterBy(entityPrimaryKeyInSet(?)))", "a", 1);
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1))), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"facetGroupsNegation(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", 1)
		);
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1))), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetGroupsNegation(?,filterBy(entityPrimaryKeyInSet(?)))", "a", List.of(1, 2));
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"facetGroupsNegation(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", List.of(1, 2))
		);
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("facetGroupsNegation(?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", 1, 2);
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"facetGroupsNegation(@name,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2)
		);
		assertEquals(facetGroupsNegation("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("facetGroupsNegation('a')");
		assertEquals(facetGroupsNegation("a"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("facetGroupsNegation(?)", "a");
		assertEquals(facetGroupsNegation("a"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("facetGroupsNegation('a',  WITH_DIFFERENT_GROUPS)");
		assertEquals(facetGroupsNegation("a", WITH_DIFFERENT_GROUPS), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraintUnsafe("facetGroupsNegation('a',  WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet( 1 , 5, 6)))");
		assertEquals(facetGroupsNegation("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint("facetGroupsNegation(?,?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", WITH_DIFFERENT_GROUPS, 1, 2);
		assertEquals(facetGroupsNegation("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint14);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"facetGroupsNegation(@name,@groupRelation,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2, "groupRelation", WITH_DIFFERENT_GROUPS)
		);
		assertEquals(facetGroupsNegation("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint15);
	}

	@Test
	void shouldNotParseFacetGroupsNegationConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',WITH_DIFFERENT_GROUPS,filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(?)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation(?,?,filterBy(entityPrimaryKeyInSet(?)))",  "a", "b", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(@pk)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a','b','c')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsNegation('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsNegation('a',WHATEVER)"));
	}

	@Test
	void shouldParseFacetGroupsExclusivityConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(1)))");
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(1,5,6)))");
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("facetGroupsExclusivity (  'a' , filterBy(entityPrimaryKeyInSet( 1 , 5, 6) ))");
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("facetGroupsExclusivity(?,filterBy(entityPrimaryKeyInSet(?)))", "a", 1);
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1))), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"facetGroupsExclusivity(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", 1)
		);
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1))), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("facetGroupsExclusivity(?,filterBy(entityPrimaryKeyInSet(?)))", "a", List.of(1, 2));
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"facetGroupsExclusivity(@name,filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("name", "a", "pk", List.of(1, 2))
		);
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("facetGroupsExclusivity(?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", 1, 2);
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"facetGroupsExclusivity(@name,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2)
		);
		assertEquals(facetGroupsExclusivity("a", filterBy(entityPrimaryKeyInSet(1, 2))), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("facetGroupsExclusivity('a')");
		assertEquals(facetGroupsExclusivity("a"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint("facetGroupsExclusivity(?)", "a");
		assertEquals(facetGroupsExclusivity("a"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("facetGroupsExclusivity('a',  WITH_DIFFERENT_GROUPS)");
		assertEquals(facetGroupsExclusivity("a", WITH_DIFFERENT_GROUPS), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraintUnsafe("facetGroupsExclusivity('a',  WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet( 1 , 5, 6)))");
		assertEquals(facetGroupsExclusivity("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 5, 6))), constraint13);

		final RequireConstraint constraint14 = parseRequireConstraint("facetGroupsExclusivity(?,?,filterBy(entityPrimaryKeyInSet(?,?)))", "a", WITH_DIFFERENT_GROUPS, 1, 2);
		assertEquals(facetGroupsExclusivity("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint14);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"facetGroupsExclusivity(@name,@groupRelation,filterBy(entityPrimaryKeyInSet(@pk1,@pk2)))",
			Map.of("name", "a", "pk1", 1, "pk2", 2, "groupRelation", WITH_DIFFERENT_GROUPS)
		);
		assertEquals(facetGroupsExclusivity("a", WITH_DIFFERENT_GROUPS, filterBy(entityPrimaryKeyInSet(1, 2))), constraint15);
	}

	@Test
	void shouldNotParseFacetGroupsExclusivityConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',WITH_DIFFERENT_GROUPS,filterBy(entityPrimaryKeyInSet(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(?)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity(?,?,filterBy(entityPrimaryKeyInSet(?)))",  "a", "b", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(@pk)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a','b','c')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetGroupsExclusivity('a',filterBy(entityPrimaryKeyInSet(?)))", 1));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetGroupsExclusivity('a',WHATEVER)"));
	}

	@Test
	void shouldParseFacetCalculationRulesConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("facetCalculationRules(CONJUNCTION, DISJUNCTION)");
		assertEquals(facetCalculationRules(CONJUNCTION, DISJUNCTION), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("facetCalculationRules(NEGATION, EXCLUSIVITY)");
		assertEquals(facetCalculationRules(NEGATION, EXCLUSIVITY), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("facetCalculationRules(?, ?)", NEGATION, EXCLUSIVITY);
		assertEquals(facetCalculationRules(NEGATION, EXCLUSIVITY), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("facetCalculationRules(@a, @b)", Map.of("a", NEGATION, "b", EXCLUSIVITY));
		assertEquals(facetCalculationRules(NEGATION, EXCLUSIVITY), constraint4);

		assertEquals(facetCalculationRules(DISJUNCTION, CONJUNCTION),
			parseRequireConstraint("facetCalculationRules(?,?)", null, null));
	}

	@Test
	void shouldNotParseFacetCalculationRulesConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetCalculationRules()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetCalculationRules(CONJUNCTION)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetCalculationRules(A, B)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetCalculationRules('A', 'B')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("facetCalculationRules(?,?)", "a", "b"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetCalculationRules()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetCalculationRules(CONJUNCTION)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetCalculationRules(A, B)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("facetCalculationRules('A', 'B')"));
	}

	@Test
	void shouldParseAttributeHistogramConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("attributeHistogram(20, 'a')");
		assertEquals(attributeHistogram(20, "a"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("attributeHistogram(20, 'a','b','c')");
		assertEquals(attributeHistogram(20, "a", "b", "c"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("attributeHistogram ( 20  , 'a' ,  'b' ,'c' )");
		assertEquals(attributeHistogram(20, "a", "b", "c"), constraint3);

		final RequireConstraint constraint6 = parseRequireConstraint("attributeHistogram(?, ?)", 20, "a");
		assertEquals(attributeHistogram(20, "a"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"attributeHistogram(@buckets, @attr)",
			Map.of("buckets", 20, "attr", "a")
		);
		assertEquals(attributeHistogram(20, "a"), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"attributeHistogram(?, ?)",
			20,
			List.of("a", "b")
		);
		assertEquals(attributeHistogram(20, "a", "b"), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"attributeHistogram(@buckets, @attr)",
			Map.of("buckets", 20, "attr", List.of("a", "b"))
		);
		assertEquals(attributeHistogram(20, "a", "b"), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"attributeHistogram(?, ?, ?)",
			20,
			"a",
			"b"
		);
		assertEquals(attributeHistogram(20, "a", "b"), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"attributeHistogram(@buckets, @attr1, @attr2)",
			Map.of("buckets", 20, "attr1", "a", "attr2", "b")
		);
		assertEquals(attributeHistogram(20, "a", "b"), constraint11);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("attributeHistogram (20, OPTIMIZED, 'a' ,  'b' ,'c' )");
		assertEquals(attributeHistogram(20, HistogramBehavior.OPTIMIZED, "a", "b", "c"), constraint12);

		final RequireConstraint constraint13 = parseRequireConstraint("attributeHistogram (?, ?, ?, ?, ?)", 20, HistogramBehavior.OPTIMIZED, "a", "b", "c");
		assertEquals(attributeHistogram(20, HistogramBehavior.OPTIMIZED, "a", "b", "c"), constraint13);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"attributeHistogram (@count, @beh, @attr1, @attr2, @attr3)",
			Map.of("count", 20, "beh", HistogramBehavior.OPTIMIZED, "attr1", "a", "attr2", "b", "attr3", "c")
		);
		assertEquals(attributeHistogram(20, HistogramBehavior.OPTIMIZED, "a", "b", "c"), constraint15);

		final RequireConstraint constraint14 = parseRequireConstraint("attributeHistogram (?, ?, ?)", 20, HistogramBehavior.OPTIMIZED, List.of("a", "b", "c"));
		assertEquals(attributeHistogram(20, HistogramBehavior.OPTIMIZED, "a", "b", "c"), constraint14);

		final RequireConstraint constraint16 = parseRequireConstraint(
			"attributeHistogram (@count, @beh, @attrs)",
			Map.of("count", 20, "beh", HistogramBehavior.OPTIMIZED, "attrs", List.of("a", "b", "c"))
		);
		assertEquals(attributeHistogram(20, HistogramBehavior.OPTIMIZED, "a", "b", "c"), constraint16);
	}

	@Test
	void shouldNotParseAttributeHistogramConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeHistogram(20,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeHistogram(?,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeHistogram(@buckets,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeHistogram(20,WHATEVER,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("attributeHistogram(20,OPTIMIZED,WHATEVER,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram(1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram('a',1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram('a','b')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram(20,OPTIMIZED,WHATEVER,'a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("attributeHistogram(20,'a',OPTIMIZED)"));
	}

	@Test
	void shouldParsePriceHistogramConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("priceHistogram(20)");
		assertEquals(priceHistogram(20), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("priceHistogram ( 20 )");
		assertEquals(priceHistogram(20), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("priceHistogram(?)", 20);
		assertEquals(priceHistogram(20), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("priceHistogram(@buckets)", Map.of("buckets", 20));
		assertEquals(priceHistogram(20), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraintUnsafe("priceHistogram(20, OPTIMIZED)");
		assertEquals(priceHistogram(20, HistogramBehavior.OPTIMIZED), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("priceHistogram(?, ?)", 20, HistogramBehavior.OPTIMIZED);
		assertEquals(priceHistogram(20, HistogramBehavior.OPTIMIZED), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"priceHistogram(@count, @beh)",
			Map.of("count", 20, "beh", HistogramBehavior.OPTIMIZED)
		);
		assertEquals(priceHistogram(20, HistogramBehavior.OPTIMIZED), constraint7);
	}

	@Test
	void shouldNotParsePriceHistogramConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceHistogram(20)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceHistogram(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceHistogram(@buckets)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceHistogram(10,WHATEVER)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("priceHistogram(10,STANDARD,WHATEVER)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceHistogram"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceHistogram('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("priceHistogram(10,STANDARD,WHATEVER)"));
	}

	@Test
	void shouldParseReferenceSummaryConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("referenceSummary()");
		assertEquals(referenceSummary(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("referenceSummary (  )");
		assertEquals(referenceSummary(), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("referenceSummary(COUNTS)");
		assertEquals(referenceSummary(COUNTS), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("referenceSummary( IMPACT )");
		assertEquals(referenceSummary(IMPACT), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("referenceSummary(?)", COUNTS);
		assertEquals(referenceSummary(COUNTS), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("referenceSummary(@mode)", Map.of("mode", COUNTS));
		assertEquals(referenceSummary(COUNTS), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("referenceSummary(entityFetch(attributeContentAll()))");
		assertEquals(referenceSummary(COUNTS, entityFetch(attributeContentAll())), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe("referenceSummary(IMPACT, entityFetch(attributeContentAll()))");
		assertEquals(referenceSummary(IMPACT, entityFetch(attributeContentAll())), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe("referenceSummary(IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()))");
		assertEquals(referenceSummary(IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll())), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe(
			"referenceSummary(IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()), histogramStatistics(20, 'priceIndex'))"
		);
		assertEquals(
			referenceSummaryWithHistograms(
				IMPACT,
				entityFetch(attributeContentAll()),
				entityGroupFetch(associatedDataContentAll()),
				histogramStatistics(20, "priceIndex")
			),
			constraint10
		);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"referenceSummary(?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			referenceSummary(COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint11
		);

		final RequireConstraint constraint12 = parseRequireConstraint(
			"referenceSummary(?, filterBy(attributeEquals(?, ?)))",
			COUNTS, "a", "b"
		);
		assertEquals(
			referenceSummary(COUNTS, filterBy(attributeEquals("a", "b"))),
			constraint12
		);

		final RequireConstraint constraint13 = parseRequireConstraint(
			"referenceSummary(?, orderBy(random()), entityFetch(attributeContentAll()))",
			COUNTS
		);
		assertEquals(
			new io.evitadb.api.query.require.ReferenceSummary(
				COUNTS, null, null, orderBy(random()), null,
				entityFetch(attributeContentAll())
			),
			constraint13
		);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"referenceSummary(filterBy(attributeEquals(?, ?)), orderBy(random()), entityFetch(attributeContentAll()))",
			"a", "b"
		);
		assertEquals(
			new io.evitadb.api.query.require.ReferenceSummary(
				COUNTS, filterBy(attributeEquals("a", "b")), null, orderBy(random()), null,
				entityFetch(attributeContentAll())
			),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraintUnsafe(
			"referenceSummary(histogramStatistics(20, 'priceIndex'))"
		);
		assertEquals(
			referenceSummaryWithHistograms(COUNTS, null, null, histogramStatistics(20, "priceIndex")),
			constraint15
		);
	}

	@Test
	void shouldParseReferenceSummaryWithHistogramsConstraint() {
		// the `withHistograms` suffix is an EvitaQL-level alias — the parsed in-memory constraint is
		// identical to the regular `referenceSummary` variant, but the alias clearly signals the
		// intent (and is what the constraint prints back when a histogramStatistics child is present)
		final RequireConstraint constraint1 = parseRequireConstraint("referenceSummaryWithHistograms()");
		assertEquals(referenceSummary(), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("referenceSummaryWithHistograms(IMPACT)");
		assertEquals(referenceSummary(IMPACT), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe(
			"referenceSummaryWithHistograms(IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()), histogramStatistics(20, 'priceIndex'))"
		);
		assertEquals(
			referenceSummaryWithHistograms(
				IMPACT,
				entityFetch(attributeContentAll()),
				entityGroupFetch(associatedDataContentAll()),
				histogramStatistics(20, "priceIndex")
			),
			constraint3
		);

		final RequireConstraint constraint4 = parseRequireConstraint(
			"referenceSummaryWithHistograms(?, filterBy(attributeEquals(?, ?)), orderBy(random()), entityFetch(attributeContentAll()), histogramStatistics(?, ?))",
			COUNTS, "a", "b", 20, "priceIndex"
		);
		assertEquals(
			referenceSummaryWithHistograms(
				COUNTS,
				filterBy(attributeEquals("a", "b")),
				null,
				orderBy(random()),
				null,
				entityFetch(attributeContentAll()),
				null,
				histogramStatistics(20, "priceIndex")
			),
			constraint4
		);

		// when a histogramStatistics child is present the constraint's toString() emits the
		// `withHistograms` suffix alias; when it is absent the plain `referenceSummary` is emitted
		final String withHistogramsString = constraint3.toString();
		assertTrue(withHistogramsString.startsWith("referenceSummaryWithHistograms("));

		final RequireConstraint plainConstraint = parseRequireConstraintUnsafe("referenceSummary(IMPACT, entityFetch(attributeContentAll()))");
		final String plainString = plainConstraint.toString();
		assertTrue(plainString.startsWith("referenceSummary("));
		assertFalse(plainString.startsWith("referenceSummaryWithHistograms("));

		// roundtrip: parsing the toString output of a with-histograms constraint yields an equal
		// constraint tree back
		final RequireConstraint roundtripped = parseRequireConstraintUnsafe(withHistogramsString);
		assertEquals(constraint3, roundtripped);
	}

	@Test
	void shouldNotParseReferenceSummaryConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummary(COUNTS)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummary(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummary(@mode)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummary"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummary('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummary(SOMETHING)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummary(COUNTS,IMPACT)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummary(COUNTS, attributeContent())"));
	}

	@Test
	void shouldParseReferenceSummaryOfReferenceConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter')");
		assertEquals(referenceSummaryOfReference("parameter"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("referenceSummaryOfReference (   'parameter'  )");
		assertEquals(referenceSummaryOfReference("parameter"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter',COUNTS)");
		assertEquals(referenceSummaryOfReference("parameter", COUNTS), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("referenceSummaryOfReference(  'parameter' ,   IMPACT   )");
		assertEquals(referenceSummaryOfReference("parameter", IMPACT), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("referenceSummaryOfReference(?,?)", "parameter", COUNTS);
		assertEquals(referenceSummaryOfReference("parameter", COUNTS), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("referenceSummaryOfReference(@ref,@mode)", Map.of("ref", "parameter", "mode", COUNTS));
		assertEquals(referenceSummaryOfReference("parameter", COUNTS), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter', IMPACT, entityFetch(attributeContentAll()))");
		assertEquals(referenceSummaryOfReference("parameter", IMPACT, entityFetch(attributeContentAll())), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter', entityFetch(attributeContentAll()))");
		assertEquals(referenceSummaryOfReference("parameter", COUNTS, entityFetch(attributeContentAll())), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe(
			"referenceSummaryOfReference('parameter', IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()))"
		);
		assertEquals(
			referenceSummaryOfReference("parameter", IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll())),
			constraint9
		);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe(
			"referenceSummaryOfReference('parameter', IMPACT, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()), histogramStatistics(20, 'priceIndex'))"
		);
		assertEquals(
			referenceSummaryOfReferenceWithHistograms(
				"parameter",
				IMPACT,
				entityFetch(attributeContentAll()),
				entityGroupFetch(associatedDataContentAll()),
				histogramStatistics(20, "priceIndex")
			),
			constraint10
		);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"referenceSummaryOfReference(?, ?, filterBy(attributeEquals(?, ?)), filterGroupBy(attributeEquals(?, ?)), orderBy(random()), orderGroupBy(attributeNatural(?)), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll()))",
			"parameter", COUNTS, "a", "b", "c", "d", "e"
		);
		assertEquals(
			referenceSummaryOfReference("parameter", COUNTS, filterBy(attributeEquals("a", "b")), filterGroupBy(attributeEquals("c", "d")), orderBy(random()), orderGroupBy(attributeNatural("e")), entityFetch(attributeContentAll()), entityGroupFetch(attributeContentAll())),
			constraint11
		);

		final RequireConstraint constraint12 = parseRequireConstraint(
			"referenceSummaryOfReference(?, filterBy(attributeEquals(?, ?)), entityFetch(attributeContentAll()))",
			"parameter", "a", "b"
		);
		assertEquals(
			new io.evitadb.api.query.require.ReferenceSummaryOfReference(
				"parameter", COUNTS,
				filterBy(attributeEquals("a", "b")), null, null, null,
				entityFetch(attributeContentAll())
			),
			constraint12
		);
	}

	@Test
	void shouldParseReferenceSummaryOfReferenceWithHistogramsConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe(
			"referenceSummaryOfReferenceWithHistograms('parameter')"
		);
		assertEquals(referenceSummaryOfReference("parameter"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe(
			"referenceSummaryOfReferenceWithHistograms('parameter', IMPACT, entityFetch(attributeContentAll()), histogramStatistics(20, 'priceIndex'))"
		);
		assertEquals(
			referenceSummaryOfReferenceWithHistograms(
				"parameter",
				IMPACT,
				entityFetch(attributeContentAll()),
				null,
				histogramStatistics(20, "priceIndex")
			),
			constraint2
		);

		final RequireConstraint constraint3 = parseRequireConstraint(
			"referenceSummaryOfReferenceWithHistograms(?, ?, entityFetch(attributeContentAll()), entityGroupFetch(associatedDataContentAll()), histogramStatistics(?, ?))",
			"parameter", IMPACT, 20, "priceIndex"
		);
		assertEquals(
			referenceSummaryOfReferenceWithHistograms(
				"parameter",
				IMPACT,
				entityFetch(attributeContentAll()),
				entityGroupFetch(associatedDataContentAll()),
				histogramStatistics(20, "priceIndex")
			),
			constraint3
		);

		// verify the toString suffix alias is emitted and that the output roundtrips through the parser
		final String withHistogramsString = constraint2.toString();
		assertTrue(withHistogramsString.startsWith("referenceSummaryOfReferenceWithHistograms("));
		final RequireConstraint roundtripped = parseRequireConstraintUnsafe(withHistogramsString);
		assertEquals(constraint2, roundtripped);

		final RequireConstraint plainConstraint = parseRequireConstraintUnsafe(
			"referenceSummaryOfReference('parameter', IMPACT, entityFetch(attributeContentAll()))"
		);
		assertTrue(plainConstraint.toString().startsWith("referenceSummaryOfReference("));
		assertFalse(plainConstraint.toString().startsWith("referenceSummaryOfReferenceWithHistograms("));
	}

	@Test
	void shouldNotParseReferenceSummaryOfReferenceConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummaryOfReference('parameter')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummaryOfReference(?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("referenceSummaryOfReference(@ref)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummaryOfReference"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummaryOfReference()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter', SOMETHING)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("referenceSummaryOfReference('parameter', COUNTS, IMPACT)"));
	}

	@Test
	void shouldParseHistogramStatisticsConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("histogramStatistics(20, 'priceIndex')");
		assertEquals(histogramStatistics(20, "priceIndex"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("histogramStatistics ( 20 , 'priceIndex' , 'ratingIndex' )");
		assertEquals(histogramStatistics(20, "priceIndex", "ratingIndex"), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("histogramStatistics(?, ?)", 20, "priceIndex");
		assertEquals(histogramStatistics(20, "priceIndex"), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint(
			"histogramStatistics(@buckets, @index)",
			Map.of("buckets", 20, "index", "priceIndex")
		);
		assertEquals(histogramStatistics(20, "priceIndex"), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"histogramStatistics(?, ?)",
			20,
			List.of("priceIndex", "ratingIndex")
		);
		assertEquals(histogramStatistics(20, "priceIndex", "ratingIndex"), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraintUnsafe("histogramStatistics(20, OPTIMIZED, 'priceIndex', 'ratingIndex')");
		assertEquals(histogramStatistics(20, HistogramBehavior.OPTIMIZED, "priceIndex", "ratingIndex"), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"histogramStatistics(?, ?, ?, ?)",
			20, HistogramBehavior.OPTIMIZED, "priceIndex", "ratingIndex"
		);
		assertEquals(histogramStatistics(20, HistogramBehavior.OPTIMIZED, "priceIndex", "ratingIndex"), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraintUnsafe(
			"histogramStatistics(20, entityFetch(attributeContentAll()), 'priceIndex')"
		);
		assertEquals(
			histogramStatistics(20, entityFetch(attributeContentAll()), "priceIndex"),
			constraint8
		);

		final RequireConstraint constraint9 = parseRequireConstraintUnsafe(
			"histogramStatistics(20, entityFetch(attributeContentAll()), 'priceIndex', 'ratingIndex')"
		);
		assertEquals(
			histogramStatistics(20, entityFetch(attributeContentAll()), "priceIndex", "ratingIndex"),
			constraint9
		);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"histogramStatistics(?, entityFetch(attributeContentAll()), ?)",
			20, "priceIndex"
		);
		assertEquals(
			histogramStatistics(20, entityFetch(attributeContentAll()), "priceIndex"),
			constraint10
		);
	}

	/**
	 * Positional parameters are consumed in the order they are visited, so the bucket count, which comes first in the
	 * query, must take the first value even when the nested fetch has a parameter of its own.
	 */
	@Test
	@DisplayName("should bind positional parameters in query order when the nested fetch has its own")
	void shouldBindPositionalParametersInQueryOrderWhenHistogramFetchHasParameters() {
		final RequireConstraint constraint = parseRequireConstraint(
			"histogramStatistics(?, entityFetch(attributeContent(?)), ?)",
			20, "code", "priceIndex"
		);
		assertEquals(
			histogramStatistics(20, entityFetch(attributeContent("code")), "priceIndex"),
			constraint
		);
	}

	/**
	 * Tests the printed representation of histogram statistics with a nested fetch.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Histogram statistics with a nested fetch")
	class HistogramFetchRoundTripTest {

		/**
		 * Checks the literal and positional parameter output for a single index and multiple indexes.
		 *
		 * @param explicitBehavior whether to set a histogram behavior
		 * @param multipleIndexes whether to use more than one histogram index
		 */
		@ParameterizedTest
		@CsvSource({"false, false", "false, true", "true, false", "true, true"})
		@DisplayName("Parse the Java output with and without an explicit behavior")
		void shouldParsePrintedHistogramStatisticsWhenFetchIsLast(boolean explicitBehavior, boolean multipleIndexes) {
			final EntityFetch fetch = entityFetch(attributeContent("code"));
			final String[] indexNames = multipleIndexes
				? new String[]{"priceIndex", "ratingIndex"}
				: new String[]{"priceIndex"};
			final RequireConstraint original = explicitBehavior
				? histogramStatistics(20, HistogramBehavior.OPTIMIZED, fetch, indexNames)
				: histogramStatistics(20, fetch, indexNames);
			final Query query = Query.query(collection("product"), require(original));
			final StringWithParameters extracted = query.toStringWithParameterExtraction();

			assertAll(
				() -> assertEquals(original, parseRequireConstraintUnsafe(original.toString())),
				() -> assertEquals(
					query,
					DefaultQueryParser.getInstance()
						.parseQuery(extracted.query(), new ArrayList<>(extracted.parameters()))
				)
			);
		}

		/**
		 * Checks named bindings in the printed argument order.
		 */
		@Test
		@DisplayName("Bind named parameters when the fetch follows the index names")
		void shouldBindNamedParametersWhenHistogramFetchIsLast() {
			final RequireConstraint original = histogramStatistics(
				20, HistogramBehavior.OPTIMIZED, entityFetch(attributeContent("code")), "priceIndex", "ratingIndex"
			);

			assertEquals(
				original,
				parseRequireConstraint(
					"histogramStatistics(@buckets,@behavior,@price,@rating,entityFetch(attributeContent(@attribute)))",
					Map.of("buckets", 20, "behavior", HistogramBehavior.OPTIMIZED, "price", "priceIndex",
						"rating", "ratingIndex", "attribute", "code")
				)
			);
		}

		/**
		 * Checks that the nested histogram survives printing and parsing in each reference summary spelling.
		 *
		 * @param namedReference whether the summary targets a single reference
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Parse a printed reference summary containing a histogram with a fetch")
		void shouldParsePrintedHistogramStatisticsWhenNestedInReferenceSummary(boolean namedReference) {
			final ReferenceHistogramStatistics histogram =
				histogramStatistics(20, entityFetch(attributeContent("code")), "priceIndex");
			final RequireConstraint original = namedReference
				? referenceSummaryOfReferenceWithHistograms("parameter", IMPACT, null, null, histogram)
				: referenceSummaryWithHistograms(IMPACT, null, null, histogram);
			final String printed = original.toString();

			assertAll(
				() -> assertEquals(original, parseRequireConstraintUnsafe(printed)),
				() -> assertEquals(original, parseRequireConstraintUnsafe(printed.replace("WithHistograms(", "(")))
			);
		}

		/**
		 * Checks the documented order with an explicit behavior before the fetch and an index name after it.
		 */
		@Test
		@DisplayName("Parse the documented histogram statistics example")
		void shouldParseDocumentedHistogramStatisticsWhenBehaviorPrecedesFetch() {
			assertEquals(
				histogramStatistics(
					20, HistogramBehavior.STANDARD, entityFetch(attributeContent("code")), "priceIndex"
				),
				parseRequireConstraintUnsafe(
					"histogramStatistics(20, STANDARD, entityFetch(attributeContent('code')), \"priceIndex\")"
				)
			);
		}

		/**
		 * Checks that positional parameters follow the query order for either placement of the optional behavior
		 * when the fetch precedes the index names.
		 */
		@Test
		@DisplayName("Bind each positional parameter in query order when the fetch precedes the indexes")
		void shouldBindPositionalParametersWhenHistogramFetchPrecedesIndexes() {
			final RequireConstraint original = histogramStatistics(
				20, HistogramBehavior.OPTIMIZED, entityFetch(attributeContent("code")), "priceIndex"
			);

			assertAll(
				() -> assertEquals(original, parseRequireConstraint(
					"histogramStatistics(?, ?, entityFetch(attributeContent(?)), ?)",
					20, HistogramBehavior.OPTIMIZED, "code", "priceIndex"
				)),
				() -> assertEquals(original, parseRequireConstraint(
					"histogramStatistics(?, entityFetch(attributeContent(?)), ?, ?)",
					20, "code", HistogramBehavior.OPTIMIZED, "priceIndex"
				))
			);
		}

		/**
		 * Checks the child type restriction on facet summaries.
		 *
		 * @param prefix facet summary name and any arguments preceding the histogram
		 */
		@ParameterizedTest
		@ValueSource(strings = {"facetSummary(", "facetSummaryOfReference('parameter',"})
		@DisplayName("Reject histogram statistics as a child of a facet summary")
		void shouldRejectHistogramStatisticsWhenNestedInFacetSummary(@Nonnull String prefix) {
			final EvitaSyntaxException exception = assertThrows(
				EvitaSyntaxException.class,
				() -> parseRequireConstraintUnsafe(
					prefix + "histogramStatistics(20,'priceIndex',entityFetch(attributeContent('code'))))"
				)
			);
			assertTrue(exception.getMessage().contains("Invalid child constraint `histogramStatistics`"));
		}
	}

	@Test
	void shouldNotParseHistogramStatisticsConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("histogramStatistics(20, 'priceIndex')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("histogramStatistics(?, ?)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("histogramStatistics(@buckets, @index)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("histogramStatistics(20, WHATEVER, 'priceIndex')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("histogramStatistics"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("histogramStatistics()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("histogramStatistics(20)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("histogramStatistics('priceIndex')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("histogramStatistics(20, 'priceIndex', OPTIMIZED)"));
	}

	@Test
	void shouldParseHierarchyDistanceConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("distance(1)");
		assertEquals(distance(1), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("distance(?)", 1);
		assertEquals(distance(1), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("distance(@dist)", Map.of("dist", 1));
		assertEquals(distance(1), constraint3);
	}

	@Test
	void shouldNotParseHierarchyDistanceConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("distance"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("distance('str')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("distance(1)"));
	}

	@Test
	void shouldParseHierarchyLevelConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("level(1)");
		assertEquals(level(1), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint("level(?)", 1);
		assertEquals(level(1), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint("level(@lev)", Map.of("lev", 1));
		assertEquals(level(1), constraint3);
	}

	@Test
	void shouldNotParseHierarchyLevelConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("level"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("level('str')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("level(1)"));
	}

	@Test
	void shouldParseHierarchyNodeConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("node(filterBy(entityPrimaryKeyInSet(1)))");
		assertEquals(node(filterBy(entityPrimaryKeyInSet(1))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraint(
			"node(filterBy(entityPrimaryKeyInSet(?)))",
			1
		);
		assertEquals(node(filterBy(entityPrimaryKeyInSet(1))), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraint(
			"node(filterBy(entityPrimaryKeyInSet(@pk)))",
			Map.of("pk", 1)
		);
		assertEquals(node(filterBy(entityPrimaryKeyInSet(1))), constraint3);
	}

	@Test
	void shouldNotParseHierarchyNodeConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("node"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("node(1)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("node(entityPrimaryKeyInSet(1))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("node(filterBy(entityPrimaryKeyInSet(1)))"));
	}

	@Test
	void shouldParseHierarchyStopAtConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("stopAt(distance(1))");
		assertEquals(stopAt(distance(1)), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("stopAt(level(1))");
		assertEquals(stopAt(level(1)), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("stopAt(node(filterBy(entityPrimaryKeyInSet(1))))");
		assertEquals(stopAt(node(filterBy(entityPrimaryKeyInSet(1)))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("stopAt(distance(?))", 1);
		assertEquals(stopAt(distance(1)), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("stopAt(level(?))", 1);
		assertEquals(stopAt(level(1)), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("stopAt(node(filterBy(entityPrimaryKeyInSet(?))))", 1);
		assertEquals(stopAt(node(filterBy(entityPrimaryKeyInSet(1)))), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("stopAt(distance(@dist))", Map.of("dist", 1));
		assertEquals(stopAt(distance(1)), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint("stopAt(level(@lev))", Map.of("lev", 1));
		assertEquals(stopAt(level(1)), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint("stopAt(node(filterBy(entityPrimaryKeyInSet(@pk))))", Map.of("pk", 1));
		assertEquals(stopAt(node(filterBy(entityPrimaryKeyInSet(1)))), constraint9);
	}

	@Test
	void shouldNotParseHierarchyStopAtConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("stopAt"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("stopAt(stopAt(distance(1)))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("stopAt(level(1),distance(1))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("stopAt(level(1))"));
	}

	@Test
	void shouldParseHierarchyStatisticsConstraint() {
		final RequireConstraint constraint0 = parseRequireConstraintUnsafe("statistics()");
		assertEquals(statistics(), constraint0);

		final RequireConstraint constraint11 = parseRequireConstraintUnsafe("statistics(CHILDREN_COUNT)");
		assertEquals(statistics(StatisticsType.CHILDREN_COUNT), constraint11);

		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("statistics(COMPLETE_FILTER)");
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("statistics(COMPLETE_FILTER, CHILDREN_COUNT)");
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("statistics(COMPLETE_FILTER, CHILDREN_COUNT, QUERIED_ENTITY_COUNT)");
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("statistics(?)", StatisticsBase.COMPLETE_FILTER);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER), constraint4);

		final RequireConstraint constraint12 = parseRequireConstraint("statistics(?)", StatisticsType.CHILDREN_COUNT);
		assertEquals(statistics(StatisticsType.CHILDREN_COUNT), constraint12);

		final RequireConstraint constraint5 = parseRequireConstraint("statistics(?, ?)", StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("statistics(?, ?, ?)", StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"statistics(@base)",
			Map.of("base", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER), constraint7);

		final RequireConstraint constraint13 = parseRequireConstraint(
			"statistics(@type)",
			Map.of("type", StatisticsType.CHILDREN_COUNT)
		);
		assertEquals(statistics(StatisticsType.CHILDREN_COUNT), constraint13);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"statistics(@base, @type)",
			Map.of(
				"base", StatisticsBase.COMPLETE_FILTER,
				"type", StatisticsType.CHILDREN_COUNT
			)
		);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"statistics(@base, @type, @type2)",
			Map.of(
				"base", StatisticsBase.COMPLETE_FILTER,
				"type", StatisticsType.CHILDREN_COUNT,
				"type2", StatisticsType.QUERIED_ENTITY_COUNT
			)
		);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"statistics(@settings)",
			Map.of(
				"settings", List.of(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT)
			)
		);
		assertEquals(statistics(StatisticsBase.COMPLETE_FILTER, StatisticsType.CHILDREN_COUNT, StatisticsType.QUERIED_ENTITY_COUNT), constraint10);
	}

	@Test
	void shouldNotParseHierarchyStatisticsConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("statistics"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("statistics('CHILDREN_COUNT')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("statistics(COMPLETE_FILTER,COMPLETE_FILTER)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("statistics(CHILDREN_COUNT)"));
	}

	@Test
	void shouldParseHierarchyFromRootConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("fromRoot(?)", "megaMenu");
		assertEquals(fromRoot("megaMenu"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("fromRoot('megaMenu', statistics(COMPLETE_FILTER))");
		assertEquals(fromRoot("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("fromRoot('megaMenu', entityFetch(attributeContent('code')))");
		assertEquals(fromRoot("megaMenu", entityFetch(attributeContent("code"))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("fromRoot('megaMenu', entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))");
		assertEquals(fromRoot("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"fromRoot(?, statistics(?))",
			"megaMenu", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(fromRoot("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"fromRoot(?, entityFetch(attributeContent(?)), statistics(?))",
			"megaMenu", "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(fromRoot("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"fromRoot(@out, statistics(@stat))",
			Map.of("out", "megaMenu", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(fromRoot("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"fromRoot(@out, entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("out", "megaMenu", "name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(fromRoot("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint8);
	}

	@Test
	void shouldNotParseHierarchyFromRootConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromRoot"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromRoot(statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromRoot(entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromRoot('megaMenu', statistics(COMPLETE_FILTER), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("fromRoot('megaMenu')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("fromRoot('megaMenu', statistics(COMPLETE_FILTER))"));
	}

	@Test
	void shouldParseHierarchyFromNodeConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe(
			"fromNode('megaMenu',node(filterBy(entityPrimaryKeyInSet(1))))"
		);
		assertEquals(fromNode("megaMenu", node(filterBy(entityPrimaryKeyInSet(1)))), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe(
			"fromNode('megaMenu', node(filterBy(entityPrimaryKeyInSet(1))), statistics(COMPLETE_FILTER))"
		);
		assertEquals(
			fromNode("megaMenu", node(filterBy(entityPrimaryKeyInSet(1))), statistics(StatisticsBase.COMPLETE_FILTER)),
			constraint2
		);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe(
			"fromNode('megaMenu', node(filterBy(entityPrimaryKeyInSet(1))), entityFetch(attributeContent('code')))"
		);
		assertEquals(
			fromNode("megaMenu", node(filterBy(entityPrimaryKeyInSet(1))), entityFetch(attributeContent("code"))),
			constraint3
		);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe(
			"fromNode('megaMenu', node(filterBy(entityPrimaryKeyInSet(1))), entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))"
		);
		assertEquals(
			fromNode(
				"megaMenu",
				node(filterBy(entityPrimaryKeyInSet(1))),
				entityFetch(attributeContent("code")),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint4
		);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"fromNode(?, node(filterBy(entityPrimaryKeyInSet(?))), statistics(?))",
			"megaMenu", 1, StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(
			fromNode("megaMenu", node(filterBy(entityPrimaryKeyInSet(1))), statistics(StatisticsBase.COMPLETE_FILTER)),
			constraint5
		);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"fromNode(?, node(filterBy(entityPrimaryKeyInSet(?))), entityFetch(attributeContent(?)), statistics(?))",
			"megaMenu", 1, "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(
			fromNode(
				"megaMenu",
				node(filterBy(entityPrimaryKeyInSet(1))),
				entityFetch(attributeContent("code")),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint6
		);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"fromNode(@out, node(filterBy(entityPrimaryKeyInSet(@pk))), statistics(@stat))",
			Map.of("out", "megaMenu", "pk", 1, "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(
			fromNode(
				"megaMenu",
				node(filterBy(entityPrimaryKeyInSet(1))),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint7
		);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"fromNode(@out, node(filterBy(entityPrimaryKeyInSet(@pk))), entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("out", "megaMenu", "pk", 1, "name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(
			fromNode(
				"megaMenu",
				node(filterBy(entityPrimaryKeyInSet(1))),
				entityFetch(attributeContent("code")),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint8
		);
	}

	@Test
	void shouldNotParseHierarchyFromNodeConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode(node(filterBy(entityPrimaryKeyInSet(1))), statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode(node(filterBy(entityPrimaryKeyInSet(1))), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode('megaMenu', node(filterBy(entityPrimaryKeyInSet(1))), statistics(COMPLETE_FILTER), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode('megaMenu', entityFetch(attributeContent('code')), node(filterBy(entityPrimaryKeyInSet(1))), statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("fromNode('megaMenu', entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("fromNode('megaMenu', node(filterBy(entityPrimaryKeyInSet(1))), entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))"));
	}

	@Test
	void shouldParseHierarchyChildrenConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("children('megaMenu')");
		assertEquals(children("megaMenu"), constraint1);

		final RequireConstraint constraint1a = parseRequireConstraint("children(?)", "megaMenu");
		assertEquals(children("megaMenu"), constraint1a);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("children('megaMenu', statistics(COMPLETE_FILTER))");
		assertEquals(children("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("children('megaMenu', entityFetch(attributeContent('code')))");
		assertEquals(children("megaMenu", entityFetch(attributeContent("code"))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("children('megaMenu', entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))");
		assertEquals(children("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"children(?, statistics(?))",
			"megaMenu", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(children("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"children(?, entityFetch(attributeContent(?)), statistics(?))",
			"megaMenu", "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(children("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"children(@out, statistics(@stat))",
			Map.of("out", "megaMenu", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(children("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"children(@out, entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("out", "megaMenu", "name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(children("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint8);
	}

	@Test
	void shouldNotParseHierarchyChildrenConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("children"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("children(statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("children(entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("children('megaMenu', statistics(COMPLETE_FILTER), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("children('megaMenu', statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("children('megaMenu')"));
	}

	@Test
	void shouldParseHierarchySiblingsConstraint() {
		final RequireConstraint constraint9 = parseRequireConstraint("siblings()");
		assertEquals(siblings(), constraint9);

		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("siblings('megaMenu')");
		assertEquals(siblings("megaMenu"), constraint1);

		final RequireConstraint constraint1a = parseRequireConstraint("siblings(?)", "megaMenu");
		assertEquals(siblings("megaMenu"), constraint1a);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("siblings('megaMenu', statistics(COMPLETE_FILTER))");
		assertEquals(siblings("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint2);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("siblings(statistics(COMPLETE_FILTER))");
		assertEquals(siblings(statistics(StatisticsBase.COMPLETE_FILTER)), constraint10);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("siblings('megaMenu', entityFetch(attributeContent('code')))");
		assertEquals(siblings("megaMenu", entityFetch(attributeContent("code"))), constraint3);

		final RequireConstraint constraint11 = parseRequireConstraintUnsafe("siblings(entityFetch(attributeContent('code')))");
		assertEquals(siblings(entityFetch(attributeContent("code"))), constraint11);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("siblings('megaMenu', entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))");
		assertEquals(siblings("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint4);

		final RequireConstraint constraint12 = parseRequireConstraintUnsafe("siblings(entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))");
		assertEquals(siblings(entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint12);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"siblings(?, statistics(?))",
			"megaMenu", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(siblings("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint5);

		final RequireConstraint constraint13 = parseRequireConstraint("siblings(statistics(?))", StatisticsBase.COMPLETE_FILTER);
		assertEquals(siblings(statistics(StatisticsBase.COMPLETE_FILTER)), constraint13);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"siblings(?, entityFetch(attributeContent(?)), statistics(?))",
			"megaMenu", "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(siblings("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint6);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"siblings(entityFetch(attributeContent(?)), statistics(?))",
			"code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(siblings(entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint14);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"siblings(@out, statistics(@stat))",
			Map.of("out", "megaMenu", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(siblings("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint7);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"siblings(statistics(@stat))",
			Map.of("stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(siblings(statistics(StatisticsBase.COMPLETE_FILTER)), constraint15);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"siblings(@out, entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("out", "megaMenu", "name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(siblings("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint8);

		final RequireConstraint constraint16 = parseRequireConstraint(
			"siblings(entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(siblings(entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint16);
	}

	@Test
	void shouldNotParseHierarchySiblingsConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("siblings"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("siblings('megaMenu', statistics(COMPLETE_FILTER), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("siblings('megaMenu', statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("siblings('megaMenu')"));
	}

	@Test
	void shouldParseHierarchyParentsConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("parents(?)", "megaMenu");
		assertEquals(parents("megaMenu"), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("parents('megaMenu', statistics(COMPLETE_FILTER))");
		assertEquals(parents("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("parents('megaMenu', entityFetch(attributeContent('code')))");
		assertEquals(parents("megaMenu", entityFetch(attributeContent("code"))), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe("parents('megaMenu', entityFetch(attributeContent('code')), statistics(COMPLETE_FILTER))");
		assertEquals(parents("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint4);

		final RequireConstraint constraint9 = parseRequireConstraint("parents(?, siblings())", "megaMenu");
		assertEquals(parents("megaMenu", siblings()), constraint9);

		final RequireConstraint constraint16 = parseRequireConstraintUnsafe(
			"parents('megaMenu', siblings(), statistics(COMPLETE_FILTER))"
		);
		assertEquals(
			parents(
				"megaMenu",
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint16
		);

		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("parents('megaMenu', entityFetch(attributeContent('code')), siblings())");
		assertEquals(parents("megaMenu", entityFetch(attributeContent("code")), siblings()), constraint10);

		final RequireConstraint constraint11 = parseRequireConstraintUnsafe(
			"parents('megaMenu', entityFetch(attributeContent('code')), siblings(), statistics(COMPLETE_FILTER))"
		);
		assertEquals(
			parents(
				"megaMenu",
				entityFetch(attributeContent("code")),
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint11
		);

		final RequireConstraint constraint5 = parseRequireConstraint(
			"parents(?, statistics(?))",
			"megaMenu", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(parents("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"parents(?, entityFetch(attributeContent(?)), statistics(?))",
			"megaMenu", "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(parents("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"parents(@out, statistics(@stat))",
			Map.of("out", "megaMenu", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(parents("megaMenu", statistics(StatisticsBase.COMPLETE_FILTER)), constraint7);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"parents(@out, entityFetch(attributeContent(@name)), statistics(@stat))",
			Map.of("out", "megaMenu", "name", "code", "stat", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(parents("megaMenu", entityFetch(attributeContent("code")), statistics(StatisticsBase.COMPLETE_FILTER)), constraint8);

		final RequireConstraint constraint14 = parseRequireConstraint(
			"parents(?, entityFetch(attributeContent(?)), siblings(), statistics(?))",
			"megaMenu", "code", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(
			parents(
				"megaMenu",
				entityFetch(attributeContent("code")),
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraint(
			"parents(@out, entityFetch(attributeContent(@name)), siblings(), statistics(@base))",
			Map.of("out", "megaMenu", "name", "code", "base", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(
			parents(
				"megaMenu",
				entityFetch(attributeContent("code")),
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint15
		);

		final RequireConstraint constraint17 = parseRequireConstraint(
			"parents(?, siblings(), statistics(?))",
			"megaMenu", StatisticsBase.COMPLETE_FILTER
		);
		assertEquals(
			parents(
				"megaMenu",
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraint(
			"parents(@out, siblings(), statistics(@base))",
			Map.of("out", "megaMenu", "base", StatisticsBase.COMPLETE_FILTER)
		);
		assertEquals(
			parents(
				"megaMenu",
				siblings(),
				statistics(StatisticsBase.COMPLETE_FILTER)
			),
			constraint18
		);
	}

	@Test
	void shouldNotParseHierarchyParentsConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("parents"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("parents(statistics(COMPLETE_FILTER))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("parents(entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("parents('megaMenu', statistics(COMPLETE_FILTER), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("parents('megaMenu', siblings(), entityFetch(attributeContent('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("parents('megaMenu')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("parents('megaMenu', statistics(COMPLETE_FILTER))"));
	}

	@Test
	void shouldParseHierarchyOfSelfConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("hierarchyOfSelf(fromRoot('megaMenu'))");
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu")), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("hierarchyOfSelf(fromRoot('megaMenu'), parents('parents', siblings()))");
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu"), parents("parents", siblings())), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe(
			"hierarchyOfSelf(orderBy(attributeNatural('code')), fromRoot('megaMenu'))"
		);
		assertEquals(
			hierarchyOfSelf(orderBy(attributeNatural("code")), fromRoot("megaMenu")),
			constraint3
		);

		final RequireConstraint constraint4 = parseRequireConstraintUnsafe(
			"hierarchyOfSelf(orderBy(attributeNatural('code')), fromRoot('megaMenu'), parents('parents', siblings()))"
		);
		assertEquals(
			hierarchyOfSelf(
				orderBy(attributeNatural("code")),
				fromRoot("megaMenu"),
				parents("parents", siblings())
			),
			constraint4
		);

		final RequireConstraint constraint5 = parseRequireConstraint("hierarchyOfSelf(fromRoot(?))", "megaMenu");
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu")), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint(
			"hierarchyOfSelf(fromRoot(?), parents(?, siblings()))",
			"megaMenu", "parents"
		);
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu"), parents("parents", siblings())), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"hierarchyOfSelf(orderBy(attributeNatural(?)), fromRoot(?))",
			"code", "megaMenu"
		);
		assertEquals(
			hierarchyOfSelf(orderBy(attributeNatural("code")), fromRoot("megaMenu")),
			constraint7
		);

		final RequireConstraint constraint8 = parseRequireConstraint(
			"hierarchyOfSelf(fromRoot(@out))",
			Map.of("out", "megaMenu")
		);
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu")), constraint8);

		final RequireConstraint constraint9 = parseRequireConstraint(
			"hierarchyOfSelf(fromRoot(@out1), parents(@out2, siblings()))",
			Map.of("out1", "megaMenu", "out2", "parents")
		);
		assertEquals(hierarchyOfSelf(fromRoot("megaMenu"), parents("parents", siblings())), constraint9);

		final RequireConstraint constraint10 = parseRequireConstraint(
			"hierarchyOfSelf(orderBy(attributeNatural(@name)), fromRoot(@out))",
			Map.of("name", "code", "out", "megaMenu")
		);
		assertEquals(
			hierarchyOfSelf(orderBy(attributeNatural("code")), fromRoot("megaMenu")),
			constraint10
		);
	}

	@Test
	void shouldNotParseHierarchyOfSelfConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf()"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf(attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf(orderBy(random()))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfSelf(fromRoot('megaMenu'), orderBy(attributeNatural('code')))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("hierarchyOfSelf(fromRoot('megaMenu'))"));
	}

	@Test
	void shouldParseHierarchyOfReferenceConstraint() {
		final RequireConstraint constraint10 = parseRequireConstraintUnsafe("hierarchyOfReference('a', fromRoot('megaMenu'))");
		assertEquals(
			hierarchyOfReference("a", fromRoot("megaMenu")),
			constraint10
		);

		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("hierarchyOfReference('a', LEAVE_EMPTY, fromRoot('megaMenu'))");
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
			constraint1
		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("hierarchyOfReference('a', 'b', LEAVE_EMPTY, fromRoot('megaMenu'))");
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
//			constraint2
//		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint3 = parseRequireConstraintUnsafe(
//			"hierarchyOfReference('a', 'b', LEAVE_EMPTY, orderBy(random()), fromRoot('megaMenu'))"
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
//			constraint3
//		);

		final RequireConstraint constraint11 = parseRequireConstraint(
			"hierarchyOfReference(?, fromRoot(?))",
			"a", "megaMenu"
		);
		assertEquals(
			hierarchyOfReference("a", fromRoot("megaMenu")),
			constraint11
		);

		final RequireConstraint constraint4 = parseRequireConstraint(
			"hierarchyOfReference(?, ?, fromRoot(?))",
			"a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "megaMenu"
		);
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
			constraint4
		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint5 = parseRequireConstraint(
//			"hierarchyOfReference(?, ?, fromRoot(?))",
//			new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "megaMenu"
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
//			constraint5
//		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint6 = parseRequireConstraint(
//			"hierarchyOfReference(?, ?, orderBy(random()), fromRoot(?))",
//			new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "megaMenu"
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
//			constraint6
//		);

		final RequireConstraint constraint12 = parseRequireConstraint(
			"hierarchyOfReference(@ref, fromRoot(@out))",
			Map.of("ref", "a", "out", "megaMenu")
		);
		assertEquals(
			hierarchyOfReference("a", fromRoot("megaMenu")),
			constraint12
		);

		final RequireConstraint constraint7 = parseRequireConstraint(
			"hierarchyOfReference(@ref, @beh, fromRoot(@out))",
			Map.of("ref", "a", "beh", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "out", "megaMenu")
		);
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
			constraint7
		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint8 = parseRequireConstraint(
//			"hierarchyOfReference(@refs, @beh, fromRoot(@out))",
//			Map.of("refs", new String[] {"a", "b"}, "beh", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "out", "megaMenu")
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, fromRoot("megaMenu")),
//			constraint8
//		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint13 = parseRequireConstraint(
//			"hierarchyOfReference(@refs, orderBy(random()), fromRoot(@out))",
//			Map.of("refs", new String[] {"a", "b"}, "out", "megaMenu")
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, orderBy(random()), fromRoot("megaMenu")),
//			constraint13
//		);

		// TOBEDONE LHO https://github.com/FgForrest/evitaDB/issues/155 support for multiple reference names
//		final RequireConstraint constraint9 = parseRequireConstraint(
//			"hierarchyOfReference(@refs, @beh, orderBy(random()), fromRoot(@out))",
//			Map.of("refs", new String[] {"a", "b"}, "beh", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "out", "megaMenu")
//		);
//		assertEquals(
//			hierarchyOfReference(new String[] {"a", "b"}, EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
//			constraint9
//		);

		final RequireConstraint constraint13 = parseRequireConstraintUnsafe("hierarchyOfReference('a', orderBy(random()), fromRoot('megaMenu'))");
		assertEquals(
			hierarchyOfReference("a", orderBy(random()), fromRoot("megaMenu")),
			constraint13
		);

		final RequireConstraint constraint14 = parseRequireConstraintUnsafe("hierarchyOfReference('a', LEAVE_EMPTY, orderBy(random()), fromRoot('megaMenu'))");
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
			constraint14
		);

		final RequireConstraint constraint15 = parseRequireConstraint("hierarchyOfReference(?, orderBy(random()), fromRoot(?))", "a", "megaMenu");
		assertEquals(
			hierarchyOfReference("a", orderBy(random()), fromRoot("megaMenu")),
			constraint15
		);

		final RequireConstraint constraint16 = parseRequireConstraint(
			"hierarchyOfReference(?, ?, orderBy(random()), fromRoot(?))",
			"a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "megaMenu"
		);
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
			constraint16
		);

		final RequireConstraint constraint17 = parseRequireConstraint(
			"hierarchyOfReference(@ref, orderBy(random()), fromRoot(@out))",
			Map.of("ref", "a", "out", "megaMenu")
		);
		assertEquals(
			hierarchyOfReference("a", orderBy(random()), fromRoot("megaMenu")),
			constraint17
		);

		final RequireConstraint constraint18 = parseRequireConstraint(
			"hierarchyOfReference(@ref, @beh, orderBy(random()), fromRoot(@out))",
			Map.of("ref", "a", "beh", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, "out", "megaMenu")
		);
		assertEquals(
			hierarchyOfReference("a", EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY, orderBy(random()), fromRoot("megaMenu")),
			constraint18
		);
	}

	@Test
	void shouldNotParseHierarchyOfReferenceConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("hierarchyOfReference"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfReference(attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfReference('a',attributeContent())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfReference('a')"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("hierarchyOfReference('a', LEAVE_EMPTY)"));
	}

	@Test
	void shouldParseQueryTelemetryConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraint("queryTelemetry()");
		assertEquals(queryTelemetry(), constraint1);
		assertFalse(((QueryTelemetry) constraint1).isPlanRequested());

		final RequireConstraint constraint2 = parseRequireConstraint("queryTelemetry (  )");
		assertEquals(queryTelemetry(), constraint2);

		// the parts of the profile are child constraints, so they need no unsafe mode - there is no value to inline
		final RequireConstraint constraint3 = parseRequireConstraint("queryTelemetry(plan())");
		assertEquals(queryTelemetry(plan()), constraint3);
		assertTrue(((QueryTelemetry) constraint3).isPlanRequested());

		final RequireConstraint constraint4 = parseRequireConstraint("queryTelemetry ( plan (  ) )");
		assertEquals(queryTelemetry(plan()), constraint4);

		// the string form parses back to the same constraint
		assertEquals(constraint3, parseRequireConstraint(constraint3.toString()));
	}

	@Test
	void shouldNotParseQueryTelemetryConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("queryTelemetry"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("queryTelemetry('a','b')"));
		// the released levels are gone - the plan is a child constraint now
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("queryTelemetry(PLAN)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("queryTelemetry(TIMINGS)"));
		// each part of the profile at most once
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("queryTelemetry(plan(),plan())"));
		// only the parts of the profile are accepted as children
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("queryTelemetry(page(1,20))"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("queryTelemetry(plan)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("plan('a')"));
	}

	@Test
	void shouldParseQueryTelemetryPlanConstraint() {
		assertEquals(plan(), parseRequireConstraint("plan()"));
		assertEquals(plan(), parseRequireConstraint("plan ( )"));
	}

	/** Exercises the text-ranking leaf and its use as a telemetry part. */
	@Nested
	@DisplayName("Text-ranking telemetry")
	@Tag(FULLTEXT)
	class TextRankingTelemetry {

		/** Parses signed keys, duplicates, empty arguments, and scalar or list bindings. */
		@Test
		@Tag(FULLTEXT)
		void shouldParseExplainedPrimaryKeys() {
			assertEquals(explainMissingPrimaryKeys(), parseRequireConstraint("explainMissingPrimaryKeys()"));
			assertEquals(explainMissingPrimaryKeys(-5), parseRequireConstraint("explainMissingPrimaryKeys(?)", -5));
			final RequireConstraint expected = explainMissingPrimaryKeys(2, -5, 0, 2);
			assertEquals(expected, parseRequireConstraint("explainMissingPrimaryKeys(?)", new int[]{2, -5, 0, 2}));
			assertEquals(expected, parseRequireConstraintUnsafe("explainMissingPrimaryKeys(2,-5,0,2)"));
			assertEquals(
				queryTelemetry(plan(), explainMissingPrimaryKeys(2, -5, 0, 2)),
				parseRequireConstraintUnsafe("queryTelemetry(plan(),explainMissingPrimaryKeys(2,-5,0,2))")
			);
			assertEquals(
				queryTelemetry(), parseRequireConstraint("queryTelemetry(explainMissingPrimaryKeys(?))", (Object) null)
			);
		}

		/** Rejects non-integer keys, overflow and repeated explanation parts. */
		@ParameterizedTest
		@ValueSource(strings = {
			"explainMissingPrimaryKeys('x')",
			"explainMissingPrimaryKeys(2147483648)",
			"queryTelemetry(explainMissingPrimaryKeys(1),explainMissingPrimaryKeys(2))"
		})
		@Tag(FULLTEXT)
		void shouldRejectInvalidExplainedPrimaryKeys(@Nonnull String constraint) {
			assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe(constraint));
		}

		/** The parser accepts both a standalone leaf and a direct child in a profile. */
		@Test
		@DisplayName("Parses ranking alone and alongside other telemetry parts")
		void shouldParseTextRankingWhenSyntaxIsValid() {
			assertEquals(textRanking(), parseRequireConstraint("textRanking()"));
			assertEquals(textRanking(), parseRequireConstraint("textRanking ( )"));
			assertEquals(queryTelemetry(textRanking()), parseRequireConstraint("queryTelemetry(textRanking())"));
			assertEquals(
				Query.query(collection("product"), require(textRanking())),
				DefaultQueryParser.getInstance().parseQuery("query(collection(?),require(textRanking()))", "product")
			);
			assertEquals(
				queryTelemetry(plan(), textMatching(expandedTerms(5)), textRanking()),
				parseRequireConstraintUnsafe("queryTelemetry(plan(),textMatching(expandedTerms(5)),textRanking())")
			);
		}
	}

	/** Exercises the text-matching request syntax and child validation. */
	@Nested
	@DisplayName("Text-matching telemetry")
	@Tag(FULLTEXT)
	class TextMatchingTelemetry {

		/** The EvitaQL spellings work both inside the telemetry and as standalone constraints. */
		@Test
		@DisplayName("Parses bare and limited text-matching requests")
		void shouldParseTextMatchingWhenSyntaxIsValid() {
			assertEquals(textMatching(), parseRequireConstraint("textMatching()"));
			assertEquals(textMatching(), parseRequireConstraint("textMatching ( )"));
			assertEquals(expandedTerms(5), parseRequireConstraintUnsafe("expandedTerms(5)"));
			assertEquals(
				textMatching(expandedTerms(5)), parseRequireConstraintUnsafe("textMatching(expandedTerms(5))")
			);
			assertEquals(
				queryTelemetry(plan(), textMatching(expandedTerms(5))),
				parseRequireConstraintUnsafe("queryTelemetry(plan(),textMatching(expandedTerms(5)))")
			);
		}

		/** Safe mode accepts both styles of bound limit parameters. */
		@Test
		@DisplayName("Reads positional and named parameters for the limit")
		void shouldParseExpandedTermsWhenLimitIsBound() {
			final RequireConstraint expected = textMatching(expandedTerms(5));
			assertEquals(expected, parseRequireConstraint("textMatching(expandedTerms(?))", 5));
			assertEquals(expected,
				parseRequireConstraint("textMatching(expandedTerms(@limit))", Map.of("limit", 5)));
		}

		/** The nullable factory omits the option when the literal supplies no value. */
		@Test
		@DisplayName("Treats a null limit as an omitted listing option")
		void shouldOmitExpandedTermsWhenLimitIsNull() {
			assertEquals(textMatching(), parseRequireConstraintUnsafe("textMatching(expandedTerms(null))"));
		}

		/**
		 * Placement, multiplicity and integer validation reject malformed requests.
		 *
		 * @param input the malformed EvitaQL requirement to parse
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"queryTelemetry(expandedTerms(5))", "textMatching(plan())",
			"textMatching(expandedTerms(1),expandedTerms(2))", "queryTelemetry(textMatching(),textMatching())",
			"expandedTerms(-1)", "expandedTerms(3000000000)", "expandedTerms('a')", "expandedTerms()", "textMatching",
			"textRanking(plan())", "textRanking(1)", "textRanking('a')", "textRanking",
			"queryTelemetry(textRanking(),textRanking())", "textMatching(textRanking())"
		})
		@DisplayName("Rejects malformed text-matching and ranking requests")
		void shouldRejectSyntaxWhenPlacementOrArgumentsAreInvalid(@Nonnull String input) {
			assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe(input));
		}
	}

	@Test
	void shouldParseInScopeConstraint() {
		final RequireConstraint constraint1 = parseRequireConstraintUnsafe("inScope(LIVE, facetSummary())");
		assertEquals(inScope(Scope.LIVE, facetSummary()), constraint1);

		final RequireConstraint constraint2 = parseRequireConstraintUnsafe("inScope ( LIVE , facetSummary())");
		assertEquals(inScope(Scope.LIVE, facetSummary()), constraint2);

		final RequireConstraint constraint3 = parseRequireConstraintUnsafe("inScope ( LIVE , facetSummary(), attributeHistogram(10, 'weight'))");
		assertEquals(inScope(Scope.LIVE, facetSummary(), attributeHistogram(10, "weight")), constraint3);

		final RequireConstraint constraint4 = parseRequireConstraint("inScope ( ?,    facetSummary(  ) )", Scope.ARCHIVED);
		assertEquals(inScope(Scope.ARCHIVED, facetSummary()), constraint4);

		final RequireConstraint constraint5 = parseRequireConstraint("inScope ( ?,    facetSummary(), attributeHistogram(?, ?) )", Scope.ARCHIVED, 10, "weight");
		assertEquals(inScope(Scope.ARCHIVED, facetSummary(), attributeHistogram(10, "weight")), constraint5);

		final RequireConstraint constraint6 = parseRequireConstraint("inScope ( @a,  facetSummary() )", Map.of("a", Scope.ARCHIVED));
		assertEquals(inScope(Scope.ARCHIVED, facetSummary()), constraint6);

		final RequireConstraint constraint7 = parseRequireConstraint("inScope ( @a,   facetSummary( ), attributeHistogram(@b,   @c) )", Map.of("a", Scope.ARCHIVED, "b", 10, "c", "weight"));
		assertEquals(inScope(Scope.ARCHIVED, facetSummary(), attributeHistogram(10, "weight")), constraint7);
	}

	@Test
	void shouldNotParseInScopeConstraint() {
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("inScope"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraint("inScope(LIVE)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("inScope(LIVE)"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("inScope('LIVE', facetSummary())"));
		assertThrows(EvitaSyntaxException.class, () -> parseRequireConstraintUnsafe("inScope('a','b')"));
	}

	/**
	 * Using generated EvitaQL parser tries to parse string as grammar rule "filterConstraint"
	 *
	 * @param string string to parse
	 * @param positionalArguments positional arguments to substitute
	 * @return parsed constraint
	 */
	private static RequireConstraint parseRequireConstraint(@Nonnull String string, @Nonnull Object... positionalArguments) {
		return ParserExecutor.execute(
			new ParseContext(positionalArguments),
			() -> ParserFactory.getParser(string).requireConstraint().accept(new EvitaQLRequireConstraintVisitor())
		);
	}

	/**
	 * Using generated EvitaQL parser tries to parse string as grammar rule "filterConstraint"
	 *
	 * @param string string to parse
	 * @param namedArguments named arguments to substitute
	 * @return parsed constraint
	 */
	private static RequireConstraint parseRequireConstraint(@Nonnull String string, @Nonnull Map<String, Object> namedArguments) {
		return ParserExecutor.execute(
			new ParseContext(namedArguments),
			() -> ParserFactory.getParser(string).requireConstraint().accept(new EvitaQLRequireConstraintVisitor())
		);
	}

	/**
	 * Using generated EvitaQL parser tries to parse string as grammar rule "filterConstraint"
	 *
	 * @param string string to parse
	 * @return parsed constraint
	 */
	private static RequireConstraint parseRequireConstraintUnsafe(@Nonnull String string) {
		final ParseContext context = new ParseContext();
		context.setMode(ParseMode.UNSAFE);
		return ParserExecutor.execute(
			context,
			() -> ParserFactory.getParser(string).requireConstraint().accept(new EvitaQLRequireConstraintVisitor())
		);
	}
}
