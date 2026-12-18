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

package io.evitadb.index.fulltext;

import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.data.DataItem;
import io.evitadb.dataType.data.DataItemArray;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.dataType.expression.ExpressionEvaluationContext;
import io.evitadb.exception.ExpressionEvaluationException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.SearchableTextExtractor.ExtractionMode;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link SearchableTextExtractor} - what text a stored associated data value contributes to its fulltext
 * field.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Searchable text extraction")
@Tag(ENGINE)
@Tag(FULLTEXT)
class SearchableTextExtractorTest {

	private static final ComplexDataObject ARTICLE = new ComplexDataObject(
		map(
			"title", new DataItemValue("Black shoes"),
			"views", new DataItemValue(42L),
			"blocks", new DataItemArray(
				new DataItem[]{
					map("text", new DataItemValue("first block"), "caption", new DataItemValue("photo")),
					map("text", new DataItemValue("second block")),
					map("text", new DataItemValue("first block")),
					map("text", new DataItemValue(7L))
				}
			),
			"sections", new DataItemArray(
				new DataItem[]{
					map("items", new DataItemArray(new DataItem[]{map("text", new DataItemValue("nested a"))})),
					map("items", new DataItemArray(new DataItem[]{map("text", new DataItemValue("nested b"))}))
				}
			),
			"labels", map("cs", new DataItemValue("Obuv"), "en", new DataItemValue("Shoes"))
		)
	);
	/**
	 * A tagged product: string arrays as a property, inside the elements of an array, two levels deep and nested in
	 * each other, plus an array holding a number.
	 */
	private static final ComplexDataObject TAGGED = new ComplexDataObject(
		map(
			"tags", strings("red", "leather", "red"),
			"blocks", new DataItemArray(
				new DataItem[]{
					map("tags", strings("summer", "red")),
					map("tags", strings("winter")),
					map("text", new DataItemValue("untagged"))
				}
			),
			"chapters", new DataItemArray(
				new DataItem[]{
					map(
						"sections", new DataItemArray(
							new DataItem[]{map("tags", strings("deep a")), map("tags", strings("deep b", "deep a"))}
						)
					)
				}
			),
			"matrix", new DataItemArray(new DataItem[]{strings("x", "y"), strings("z")}),
			"codes", new DataItemArray(new DataItem[]{new DataItemValue("A1"), new DataItemValue(7L)})
		)
	);

	/**
	 * Builds a map node of the passed key/value pairs, keeping their order.
	 *
	 * @param keysAndValues alternating keys and nodes
	 * @return the map node
	 */
	@Nonnull
	private static DataItemMap map(@Nonnull Object... keysAndValues) {
		final Map<String, DataItem> children = CollectionUtils.createLinkedHashMap(keysAndValues.length / 2);
		for (int i = 0; i < keysAndValues.length; i += 2) {
			children.put((String) keysAndValues[i], (DataItem) keysAndValues[i + 1]);
		}
		return new DataItemMap(children);
	}

	/**
	 * Builds an array node of string leaves, keeping their order.
	 *
	 * @param values the strings
	 * @return the array node
	 */
	@Nonnull
	private static DataItemArray strings(@Nonnull String... values) {
		final DataItem[] children = new DataItem[values.length];
		for (int i = 0; i < values.length; i++) {
			children[i] = new DataItemValue(values[i]);
		}
		return new DataItemArray(children);
	}

	/**
	 * Extracts the texts of a value with an expression in the lenient mode.
	 *
	 * @param value      the value
	 * @param expression the expression text, or `null`
	 * @return the texts
	 */
	@Nonnull
	private static Set<String> extract(@Nonnull Serializable value, @Nullable String expression) {
		return extract(value, expression, ExtractionMode.LENIENT);
	}

	/**
	 * Extracts the texts of a value with an expression in the passed mode.
	 *
	 * @param value      the value
	 * @param expression the expression text, or `null`
	 * @param mode       the extraction mode
	 * @return the texts
	 */
	@Nonnull
	private static Set<String> extract(
		@Nonnull Serializable value,
		@Nullable String expression,
		@Nonnull ExtractionMode mode
	) {
		final Expression textExpression = expression == null ? null : ExpressionFactory.parse(expression);
		return SearchableTextExtractor.extract(value, textExpression, "product", "article", mode);
	}

	@Nested
	@DisplayName("Plain values")
	class PlainValues {

		@Test
		@DisplayName("a String is one text")
		void shouldExtractString() {
			assertEquals(List.of("black shoes"), List.copyOf(extract("black shoes", null)));
		}

		@Test
		@DisplayName("a String[] contributes its distinct non-null elements")
		void shouldExtractStringArray() {
			assertEquals(
				List.of("red", "leather"),
				List.copyOf(extract(new String[]{"red", null, "leather", "red"}, null))
			);
		}

		@Test
		@DisplayName("any other type, or a complex data object without an expression, holds no text")
		void shouldExtractNothingFromOtherValues() {
			assertTrue(extract(42, null).isEmpty());
			assertTrue(extract(ARTICLE, null).isEmpty());
		}

		@Test
		@DisplayName("the runtime type decides, so a String stays a String whatever expression is passed")
		void shouldDispatchOnRuntimeType() {
			assertEquals(Set.of("black shoes"), extract("black shoes", "$value.title"));
		}

	}

	/**
	 * Helpers the indexer shares with query telemetry: the distinct texts of a searchable attribute value, and the
	 * canonical text a field records its text expression in. Unlike the extraction of an associated data value, an
	 * attribute value that holds no text is refused.
	 */
	@Nested
	@DisplayName("Searchable attribute values")
	class SearchableValues {

		@Test
		@DisplayName("a String is a single distinct value")
		void shouldCollectSingleValueWhenValueIsString() {
			assertEquals(List.of("black shoes"), List.copyOf(SearchableTextExtractor.distinctValues("black shoes")));
		}

		@Test
		@DisplayName("a String[] contributes each non-null element once, in encounter order")
		void shouldSkipNullsAndDuplicatesWhenValueIsStringArray() {
			final Set<String> values = SearchableTextExtractor.distinctValues(new String[]{"a", null, "a", "b"});

			assertEquals(List.of("a", "b"), List.copyOf(values));
		}

		@Test
		@DisplayName("collected values join the passed set, which is returned with its earlier entries")
		void shouldAddIntoPassedSetWhenCollecting() {
			final Set<String> target = CollectionUtils.createLinkedHashSet(4);
			target.add("earlier");

			final Set<String> collected =
				SearchableTextExtractor.collectValues(new String[]{"later", "earlier"}, target);

			assertSame(target, collected);
			assertEquals(List.of("earlier", "later"), List.copyOf(collected));
		}

		@Test
		@DisplayName("a value of any other type is refused, naming its class")
		void shouldThrowWhenValueIsNotText() {
			final Set<String> target = CollectionUtils.createLinkedHashSet(4);

			final GenericEvitaInternalError exception = assertThrows(
				GenericEvitaInternalError.class, () -> SearchableTextExtractor.collectValues(42, target)
			);

			assertTrue(exception.getMessage().contains("java.lang.Integer"), exception.getMessage());
			assertTrue(target.isEmpty());
		}

		@Test
		@DisplayName("an absent expression has no text")
		void shouldReturnNullWhenExpressionIsAbsent() {
			assertNull(SearchableTextExtractor.toExpressionString(null));
		}

		@Test
		@DisplayName("an expression is rendered as its canonical text")
		void shouldReturnCanonicalTextWhenExpressionIsPresent() {
			final Expression expression = ExpressionFactory.parse("$value.title");

			assertEquals("$value.title", SearchableTextExtractor.toExpressionString(expression));
		}

	}

	@Nested
	@DisplayName("Complex data objects")
	class ComplexDataObjects {

		@Test
		@DisplayName("a path selects one text")
		void shouldExtractPath() {
			assertEquals(Set.of("Black shoes"), extract(ARTICLE, "$value.title"));
		}

		@Test
		@DisplayName("a lenient spread selects its distinct string leaves and skips the others")
		void shouldExtractSpreadSkippingNonStrings() {
			assertEquals(
				List.of("first block", "second block"),
				List.copyOf(extract(ARTICLE, "$value.blocks.*[$.text]"))
			);
		}

		@Test
		@DisplayName("nested spreads are flattened")
		void shouldFlattenNestedSpreads() {
			assertEquals(Set.of("nested a", "nested b"), extract(ARTICLE, "$value.sections.*[$.items.*[$.text]]"));
		}

		@Test
		@DisplayName("a spread over a map contributes its values")
		void shouldExtractMapSpreadValues() {
			assertEquals(Set.of("Obuv", "Shoes"), extract(ARTICLE, "$value.labels.*[$]"));
		}

		@Test
		@DisplayName("an array node of strings contributes its distinct strings in both modes")
		void shouldExtractArrayNodeOfStrings() {
			assertEquals(List.of("red", "leather"), List.copyOf(extract(TAGGED, "$value.tags")));
			assertEquals(
				List.of("red", "leather"), List.copyOf(extract(TAGGED, "$value.tags", ExtractionMode.STRICT))
			);
		}

		@Test
		@DisplayName("a spread over array nodes contributes every string of every array in both modes")
		void shouldExtractSpreadOverArrayNodes() {
			assertEquals(Set.of("summer", "red", "winter"), extract(TAGGED, "$value.blocks.*[$.tags]"));
			assertEquals(
				Set.of("summer", "red", "winter"),
				extract(TAGGED, "$value.blocks.*[$.tags]", ExtractionMode.STRICT)
			);
		}

		@Test
		@DisplayName("nested spreads over array nodes and array nodes of array nodes are flattened in both modes")
		void shouldFlattenNestedArrayNodes() {
			final String nestedSpread = "$value.chapters.*[$.sections.*[$.tags]]";
			assertEquals(Set.of("deep a", "deep b"), extract(TAGGED, nestedSpread));
			assertEquals(Set.of("deep a", "deep b"), extract(TAGGED, nestedSpread, ExtractionMode.STRICT));
			assertEquals(List.of("x", "y", "z"), List.copyOf(extract(TAGGED, "$value.matrix")));
			assertEquals(List.of("x", "y", "z"), List.copyOf(extract(TAGGED, "$value.matrix", ExtractionMode.STRICT)));
		}

		@Test
		@DisplayName("an array node holding a non-string is refused strictly and skipped leniently")
		void shouldRefuseNonStringInArrayNodeInStrictMode() {
			assertEquals(Set.of("A1"), extract(TAGGED, "$value.codes"));
			final ExpressionEvaluationException exception = assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(TAGGED, "$value.codes", ExtractionMode.STRICT)
			);
			assertTrue(exception.getPrivateMessage().contains("java.lang.Long"), exception.getPrivateMessage());
			// an array node of objects holds no text - an object is navigated, not read as text
			assertTrue(extract(TAGGED, "$value.blocks").isEmpty());
		}

		@Test
		@DisplayName("a missing path or a non-string result holds no text")
		void shouldExtractNothingFromMissingOrNonString() {
			assertTrue(extract(ARTICLE, "$value.perex").isEmpty());
			assertTrue(extract(ARTICLE, "$value.views").isEmpty());
			assertTrue(extract(ARTICLE, "$value.labels").isEmpty());
		}

		/** Lenient extraction skips stored values whose shape the selector cannot evaluate. */
		@Test
		@DisplayName("an incompatible stored shape contributes no text in lenient mode")
		void shouldExtractNothingWhenStoredShapeDoesNotFitExpression() {
			assertTrue(extract(ARTICLE, "$value.blocks[10].text").isEmpty());
			assertTrue(extract(ARTICLE, "$value.title.length").isEmpty());
			assertTrue(extract(ARTICLE, "$value.blocks.*[$.text.foo]").isEmpty());
			assertTrue(extract(ARTICLE, "$value.title.*[$]", ExtractionMode.LENIENT).isEmpty());
		}

		/**
		 * EvitaEL reports a spread over a value of the wrong shape and a zero divisor as value failures. Strict
		 * extraction reports them to the writer, lenient extraction skips the value.
		 *
		 * @param expression text expression that fails on the `ARTICLE` value
		 */
		@ParameterizedTest
		@ValueSource(strings = {"$value.title.*[$]", "$value.views / 0", "$value.chapters.*[$]"})
		@DisplayName("reports EvitaEL value failures on writes and skips them in stored values")
		void shouldHandleEvitaElValueFailure(String expression) {
			final ExpressionEvaluationException failure = assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(ARTICLE, expression, ExtractionMode.STRICT)
			);
			assertInstanceOf(ExpressionEvaluationException.class, failure.getCause());
			assertTrue(extract(ARTICLE, expression, ExtractionMode.LENIENT).isEmpty());
		}

		/** An unexpected evaluator failure must propagate even when the value is stored. */
		@Test
		@DisplayName("propagates an unexpected evaluator failure in lenient mode")
		void shouldPropagateUnexpectedEvaluatorFailureInLenientMode() {
			final Expression expression = new Expression(ExpressionFactory.parse("$value.title").getOperand()) {
				@Override
				public Serializable compute(@Nonnull ExpressionEvaluationContext context) {
					throw new IllegalStateException("broken invariant");
				}
			};
			final IllegalStateException exception = assertThrows(
				IllegalStateException.class,
				() -> SearchableTextExtractor.extract(ARTICLE, expression, "product", "article", ExtractionMode.LENIENT)
			);
			assertEquals("broken invariant", exception.getMessage());
		}

		/** An unexpected evaluator failure must propagate unchanged on the write path. */
		@Test
		@DisplayName("propagates an unexpected evaluator failure in strict mode")
		void shouldPropagateUnexpectedEvaluatorFailureInStrictMode() {
			final IllegalStateException failure = new IllegalStateException("broken invariant");
			final Expression expression = new Expression(ExpressionFactory.parse("$value.title").getOperand()) {
				@Override
				public Serializable compute(@Nonnull ExpressionEvaluationContext context) {
					throw failure;
				}
			};
			final IllegalStateException exception = assertThrows(
				IllegalStateException.class,
				() -> SearchableTextExtractor.extract(ARTICLE, expression, "product", "article", ExtractionMode.STRICT)
			);
			assertSame(failure, exception);
		}

		@Test
		@DisplayName("a value fitting the expression extracts the same texts strictly and leniently")
		void shouldExtractTheSameTextsInBothModesFromAFittingValue() {
			assertEquals(
				extract(ARTICLE, "$value.labels.*[$]", ExtractionMode.STRICT),
				extract(ARTICLE, "$value.labels.*[$]", ExtractionMode.LENIENT)
			);
			assertEquals(Set.of("Black shoes"), extract(ARTICLE, "$value.title", ExtractionMode.STRICT));
		}

		@Test
		@DisplayName("the strict mode skips a missing path and nulls of a spread")
		void shouldSkipNullsInStrictMode() {
			assertTrue(extract(ARTICLE, "$value.perex", ExtractionMode.STRICT).isEmpty());
			assertEquals(
				Set.of("photo"), extract(ARTICLE, "$value.blocks.*[$.caption]", ExtractionMode.STRICT)
			);
		}

		@Test
		@DisplayName("the strict mode refuses a leaf that is not a string, naming the item, expression and type")
		void shouldRefuseNonStringLeafInStrictMode() {
			final ExpressionEvaluationException exception = assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(ARTICLE, "$value.blocks.*[$.text]", ExtractionMode.STRICT)
			);
			assertTrue(exception.getPrivateMessage().contains("`article`"), exception.getPrivateMessage());
			assertTrue(exception.getPrivateMessage().contains("`product`"), exception.getPrivateMessage());
			assertTrue(
				exception.getPrivateMessage().contains("$value.blocks.*[$.text]"),
				exception.getPrivateMessage()
			);
			assertTrue(exception.getPrivateMessage().contains("java.lang.Long"), exception.getPrivateMessage());
			assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(ARTICLE, "$value.views", ExtractionMode.STRICT)
			);
		}

		/** Strict extraction wraps a shape failure with the field and expression details. */
		@Test
		@DisplayName("wraps an incompatible written shape with the current error messages")
		void shouldRefuseFailingExpressionInStrictMode() {
			final ExpressionEvaluationException exception = assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(ARTICLE, "$value.blocks[10].text", ExtractionMode.STRICT)
			);
			assertEquals(
				"The text expression `$value.blocks[10].text` of searchable associated data `article` " +
					"of `product` cannot be evaluated over the written value: " +
					"Index `10` is out of bounds for an array of size `4`.",
				exception.getPrivateMessage()
			);
			assertEquals(
				"The text expression of searchable associated data `article` " +
					"cannot be evaluated over the written value.",
				exception.getPublicMessage()
			);
		}

		@Test
		@DisplayName("the strict mode hints at `?.*` when a plain spread meets a missing collection")
		void shouldHintAtOptionalSpreadInStrictMode() {
			final ExpressionEvaluationException exception = assertThrows(
				ExpressionEvaluationException.class,
				() -> extract(ARTICLE, "$value.chapters.*[$.text]", ExtractionMode.STRICT)
			);
			assertTrue(exception.getPrivateMessage().contains("`?.*`"), exception.getPrivateMessage());
			// the optional spread is the fix
			assertTrue(extract(ARTICLE, "$value.chapters?.*[$.text]", ExtractionMode.STRICT).isEmpty());
		}

		@Test
		@DisplayName("the same value always extracts the same texts")
		void shouldBeDeterministic() {
			assertEquals(
				extract(ARTICLE, "$value.blocks.*[$.text] ?? $value.title"),
				extract(ARTICLE, "$value.blocks.*[$.text] ?? $value.title")
			);
		}

	}

}
