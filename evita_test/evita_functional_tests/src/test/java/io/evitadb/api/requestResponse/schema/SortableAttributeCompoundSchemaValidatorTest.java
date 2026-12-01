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

package io.evitadb.api.requestResponse.schema;

import io.evitadb.api.APITestConstants;
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaTypeMutation;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.test.Entities;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Currency;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link SortableAttributeCompoundSchemaValidator} that need no running engine: the comparability rule a
 * compound sort index relies on, and the check of a global attribute type change against one consuming entity.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Sortable attribute compound schema validator")
@Tag(CONTRACT)
@Tag(SCHEMA)
class SortableAttributeCompoundSchemaValidatorTest {
	private static final String ATTRIBUTE_CODE = "code";
	private static final String ATTRIBUTE_ORDER = "order";
	private static final String ATTRIBUTE_NAME = "name";
	private static final String COMPOUND_CODE_ORDER = "codeOrder";
	private static final CatalogSchema CATALOG_SCHEMA = CatalogSchema._internalBuild(
		APITestConstants.TEST_CATALOG,
		NamingConvention.generate(APITestConstants.TEST_CATALOG),
		null,
		EnumSet.allOf(CatalogEvolutionMode.class),
		new EntitySchemaProvider() {
			@Nonnull
			@Override
			public Collection<EntitySchemaContract> getEntitySchemas() {
				return List.of();
			}

			@Nonnull
			@Override
			public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
				return Optional.empty();
			}
		}
	);

	/** Types a sort index can and cannot order. */
	@Nested
	@DisplayName("Sort comparability")
	class SortComparabilityTest {

		/**
		 * Verifies that primitive, `Comparable`, `Currency` and `Locale` types are accepted.
		 *
		 * @param type the attribute type to classify
		 * @throws AssertionError when the type is classified as non-comparable
		 */
		@ParameterizedTest
		@ValueSource(classes = {
			String.class, int.class, long.class, Integer.class, BigDecimal.class, OffsetDateTime.class,
			Currency.class, Locale.class
		})
		@DisplayName("Primitive, Comparable, Currency and Locale types are comparable")
		void shouldClassifyTypeAsComparableWhenSortIndexCanOrderIt(@Nonnull Class<?> type) {
			assertTrue(SortableAttributeCompoundSchemaValidator.isSortComparable(type));
		}

		/**
		 * Verifies that the chainable types and expressions are refused.
		 *
		 * @param type the attribute type to classify
		 * @throws AssertionError when the type is classified as comparable
		 */
		@ParameterizedTest
		@ValueSource(classes = {Predecessor.class, ReferencedEntityPredecessor.class, Expression.class})
		@DisplayName("Predecessor, ReferencedEntityPredecessor and Expression are not comparable")
		void shouldClassifyTypeAsNonComparableWhenSortIndexCannotOrderIt(@Nonnull Class<?> type) {
			assertFalse(SortableAttributeCompoundSchemaValidator.isSortComparable(type));
		}
	}

	/** A global attribute type change checked against one consuming entity before it cascades. */
	@Nested
	@DisplayName("Global attribute type change")
	class GlobalTypeChangeTest {

		/**
		 * Verifies that a compound element cannot be given a type its sort index cannot order.
		 *
		 * @throws AssertionError when the change is accepted or the refusal names the wrong compound or element
		 */
		@Test
		@DisplayName("A non-comparable type for a compound element is refused")
		void shouldRefuseGlobalTypeChangeWhenCompoundElementBecomesNonComparable() {
			final EntitySchemaContract consumer = createConsumer();

			final SortableAttributeCompoundSchemaException exception = assertThrows(
				SortableAttributeCompoundSchemaException.class,
				() -> SortableAttributeCompoundSchemaValidator.checkGlobalTypeChange(
					consumer, ATTRIBUTE_ORDER, Predecessor.class
				)
			);

			assertTrue(exception.getMessage().contains(COMPOUND_CODE_ORDER), exception::getMessage);
			assertTrue(exception.getMessage().contains("`" + ATTRIBUTE_ORDER + "`"), exception::getMessage);
			assertTrue(exception.getMessage().contains(Predecessor.class.getSimpleName()), exception::getMessage);
		}

		/**
		 * Verifies that a compound element can be given another comparable type.
		 *
		 * @throws AssertionError when the change is refused
		 */
		@Test
		@DisplayName("A comparable type for a compound element is accepted")
		void shouldAcceptGlobalTypeChangeWhenCompoundElementStaysComparable() {
			final EntitySchemaContract consumer = createConsumer();

			assertDoesNotThrow(
				() -> SortableAttributeCompoundSchemaValidator.checkGlobalTypeChange(
					consumer, ATTRIBUTE_ORDER, Long.class
				)
			);
		}

		/**
		 * Verifies that a mutation keeping the consumer's type does not re-check a stored non-comparable element.
		 *
		 * @throws AssertionError when the unchanged type is refused
		 */
		@Test
		@DisplayName("An unchanged type leaves a stored non-comparable element alone")
		void shouldIgnoreGlobalTypeChangeWhenConsumerTypeIsUnchanged() {
			final EntitySchemaContract consumer =
				withAttributeType(createConsumer(), ATTRIBUTE_ORDER, Expression.class);

			assertDoesNotThrow(
				() -> SortableAttributeCompoundSchemaValidator.checkGlobalTypeChange(
					consumer, ATTRIBUTE_ORDER, Expression.class
				)
			);
		}

		/**
		 * Verifies that retyping an attribute no compound is made of ignores the compounds of the consumer.
		 *
		 * @throws AssertionError when the change is refused because of an unrelated compound
		 */
		@Test
		@DisplayName("An attribute outside every compound may change to any type")
		void shouldIgnoreGlobalTypeChangeWhenAttributeIsNotCompoundElement() {
			final EntitySchemaContract consumer =
				withAttributeType(createConsumer(), ATTRIBUTE_ORDER, Expression.class);

			assertDoesNotThrow(
				() -> SortableAttributeCompoundSchemaValidator.checkGlobalTypeChange(
					consumer, ATTRIBUTE_NAME, Predecessor.class
				)
			);
		}
	}

	/**
	 * Builds a product schema with a `code` + `order` compound and an unrelated `name` attribute.
	 *
	 * @return the consuming entity schema
	 */
	@Nonnull
	private static EntitySchemaContract createConsumer() {
		return new InternalEntitySchemaBuilder(CATALOG_SCHEMA, EntitySchema._internalBuild(Entities.PRODUCT))
			.withAttribute(ATTRIBUTE_CODE, String.class)
			.withAttribute(ATTRIBUTE_ORDER, Integer.class)
			.withAttribute(ATTRIBUTE_NAME, String.class)
			.withSortableAttributeCompound(
				COMPOUND_CODE_ORDER,
				AttributeElement.attributeElement(ATTRIBUTE_CODE),
				AttributeElement.attributeElement(ATTRIBUTE_ORDER)
			)
			.toInstance();
	}

	/**
	 * Replaces the type of one attribute the way a schema stored before the comparability check could hold it.
	 *
	 * @param schema the schema to copy
	 * @param attributeName the attribute to retype
	 * @param type the type to store
	 * @return a copy of the schema with the attribute retyped and every compound kept
	 */
	@Nonnull
	private static EntitySchemaContract withAttributeType(
		@Nonnull EntitySchemaContract schema,
		@Nonnull String attributeName,
		@Nonnull Class<? extends Serializable> type
	) {
		final Map<String, EntityAttributeSchemaContract> attributes = new LinkedHashMap<>(schema.getAttributes());
		attributes.put(
			attributeName,
			new ModifyAttributeSchemaTypeMutation(attributeName, type, 0)
				.mutate(CATALOG_SCHEMA, attributes.get(attributeName), EntityAttributeSchemaContract.class)
		);
		return EntitySchema._internalBuildWithAttributes(schema, schema.version() + 1, attributes);
	}
}
