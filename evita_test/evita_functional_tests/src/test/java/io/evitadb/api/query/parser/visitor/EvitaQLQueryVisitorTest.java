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
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.parser.ParseContext;
import io.evitadb.api.query.parser.ParseMode;
import io.evitadb.api.query.parser.ParserExecutor;
import io.evitadb.api.query.parser.ParserFactory;
import io.evitadb.api.query.parser.exception.EvitaSyntaxException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;

/**
 * Tests for {@link EvitaQLQueryVisitor}
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2021
 */
@Tag(CONTRACT)
@Tag(QUERY)
class EvitaQLQueryVisitorTest {

    @Test
    void shouldParseQuery() {
        assertEquals(
            query(
                filterBy(attributeEquals("a", true))
            ),
            parseQuery("query(filterBy(attributeEqualsTrue(?)))", "a")
        );

        assertEquals(
            query(
                collection("a")
            ),
            parseQuery("query(collection(?))", "a")
        );

        assertEquals(
            query(
                collection("a"),
                filterBy(attributeEqualsTrue("a"))
            ),
            parseQuery("query(collection(?),filterBy(attributeEqualsTrue(?)))", "a", "a")
        );

        assertEquals(
            query(
                collection("a"),
                orderBy(attributeNatural("c"))
            ),
            parseQuery("query(collection(?),orderBy(attributeNatural(?)))", "a", "c")
        );

        assertEquals(
            query(
                collection("a"),
                require(attributeContentAll())
            ),
            parseQuery("query(collection(?),require(attributeContentAll()))", "a")
        );

        assertEquals(
            query(
                collection("a"),
                filterBy(attributeEquals("a", 1L)),
                orderBy(attributeNatural("c")),
                require(attributeContentAll())
            ),
            parseQuery(
                "query(require(attributeContentAll()),collection(?),orderBy(attributeNatural(?)),filterBy(attributeEquals(?,?)))",
                "a", "c", "a", 1L
            )
        );

        assertEquals(
            query(
                collection("a"),
                filterBy(attributeEquals("a", 1L)),
                orderBy(attributeNatural("c")),
                require(attributeContentAll())
            ),
            parseQuery(
                "query(require(attributeContentAll()),collection(@name1),orderBy(attributeNatural(@name2)),filterBy(attributeEquals(@name3,@value)))",
                Map.of(
                    "name1", "a",
                    "name2", "c",
                    "name3", "a",
                    "value", 1L
                )
            )
        );

        assertEquals(
            query(
                collection("Product"),
                filterBy(
                    referenceHaving(
                        "brand",
                        entityHaving(
                            attributeEquals("code", "sony")
                        )
                    )
                ),
                orderBy(
                    referenceProperty(
                        "brand",
                        attributeNatural("orderInBrand", OrderDirection.ASC)
                    )
                ),
                require(
                    entityFetch(
                        attributeContent("code"),
                        referenceContentWithAttributes(
                            "brand",
                            attributeContent("orderInBrand")
                        )
                    )
                )
            ),
            parseQuery("""
                query(
                    collection(?),
                    filterBy(
                        referenceHaving(
                            ?,
                            entityHaving(
                                attributeEquals(?, ?)
                            )
                        )
                    ),
                    orderBy(
                        referenceProperty(
                            ?,
                            attributeNatural(?, ?)
                        )
                    ),
                    require(
                        entityFetch(
                            attributeContent(?),
                            referenceContentWithAttributes(
                                ?,
                                attributeContent(?)
                            )
                        )
                    )
                )
                """,
                "Product",
                "brand",
                "code",
                "sony",
                "brand",
                "orderInBrand",
                OrderDirection.ASC,
                "code",
                "brand",
                "orderInBrand")
        );
    }

    @Test
    void shouldParseQueryUnsafe() {
        assertEquals(
                query(
                        collection("a")
                ),
                parseQueryUnsafe("query(collection('a'))")
        );

        assertEquals(
                query(
                        collection("a"),
                        filterBy(attributeEqualsTrue("a"))
                ),
                parseQueryUnsafe("query(collection('a'),filterBy(attributeEqualsTrue('a')))")
        );

        assertEquals(
                query(
                        collection("a"),
                        orderBy(attributeNatural("c"))
                ),
                parseQueryUnsafe("query(collection('a'),orderBy(attributeNatural('c')))")
        );

        assertEquals(
                query(
                        collection("a"),
                        require(attributeContentAll())
                ),
                parseQueryUnsafe("query(collection('a'),require(attributeContentAll()))")
        );

        assertEquals(
                query(
                        collection("a"),
                        filterBy(attributeEquals("a", 1L)),
                        orderBy(attributeNatural("c")),
                        require(attributeContentAll())
                ),
                parseQueryUnsafe("query(require(attributeContentAll()),collection('a'),orderBy(attributeNatural('c')),filterBy(attributeEquals('a',1)))")
        );

        assertEquals(
                query(
                        collection("a"),
                        filterBy(
                                and(
                                        attributeEqualsTrue("b"),
                                        attributeEquals("c", 5L)
                                )
                        ),
                        orderBy(
                                attributeNatural("c"),
                                priceNatural()
                        ),
                        require(attributeContentAll())
                ),
                parseQueryUnsafe(
                    """
                        query(
                            collection('a'),
                            filterBy(
                                and(
                                    attributeEqualsTrue('b'),
                                    attributeEquals('c', 5)
                                )
                            ),
                            orderBy(
                                attributeNatural('c'),
                                priceNatural()
                            ),
                            require(
                                attributeContentAll()
                            )
                        )
                        """
                )
        );
    }

    @Test
    @DisplayName("Should parse fulltext query and re-parse its string form")
	@Tag(FULLTEXT)
    void shouldParseFulltextQueryAndReparseItsStringForm() {
        final Query expected = query(
            collection("Product"),
            filterBy(
                entityLocaleEquals(Locale.forLanguageTag("cs")),
                textMatches("černá kožená bunda", inAttribute("name"), inAttribute("description"))
            ),
            orderBy(relevanceText())
        );

        final Query parsed = parseQueryUnsafe(
            "query(collection('Product'),filterBy(entityLocaleEquals('cs'),"
				+ "textMatches('černá kožená bunda',inAttribute('name'),inAttribute('description'))),"
				+ "orderBy(relevanceText()))"
        );
        assertEquals(expected, parsed);

        // the Java driver sends the string form of the query over gRPC, so it must parse back to the same query
        assertEquals(expected, parseQueryUnsafe(expected.toString()));
    }

    @Test
    void shouldNotParseQuery() {
        assertThrows(EvitaSyntaxException.class, () -> parseQuery("query(require(attributeContentAll()),collection('a'),orderBy(attributeNatural('c')),filterBy(attributeEquals('a',1)))"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query()"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),attributeEquals('b',1))"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),attributeContent('b'))"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),attributeContentAll())"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),filterBy(attributeEquals('b',1)),attributeEquals('c',1))"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),orderBy(attributeContent('c')),attributeContent('b'))"));
        assertThrows(EvitaSyntaxException.class, () -> parseQueryUnsafe("query(collection('a'),require(entityFetch()),attributeContentAll())"));
    }


    /**
     * Using generated EvitaQL parser tries to parse string as grammar rule "query"
     *
     * @param string string to parse
     * @return query
     */
    private Query parseQueryUnsafe(@Nonnull String string) {
        final ParseContext context = new ParseContext();
        context.setMode(ParseMode.UNSAFE);
        return ParserExecutor.execute(
            context,
            () -> ParserFactory.getParser(string).query().accept(new EvitaQLQueryVisitor())
        );
    }

    /**
     * Using generated EvitaQL parser tries to parse string as grammar rule "query"
     *
     * @param string string to parse
     * @param positionalArguments positional arguments to substitute
     * @return query
     */
    private Query parseQuery(@Nonnull String string, @Nonnull Object... positionalArguments) {
        return ParserExecutor.execute(
            new ParseContext(positionalArguments),
            () -> ParserFactory.getParser(string).query().accept(new EvitaQLQueryVisitor())
        );
    }

    /**
     * Using generated EvitaQL parser tries to parse string as grammar rule "query"
     *
     * @param string string to parse
     * @param namedArguments named arguments to substitute
     * @return query
     */
    private Query parseQuery(@Nonnull String string, @Nonnull Map<String, Object> namedArguments) {
        return ParserExecutor.execute(
            new ParseContext(namedArguments),
            () -> ParserFactory.getParser(string).query().accept(new EvitaQLQueryVisitor())
        );
    }
}
