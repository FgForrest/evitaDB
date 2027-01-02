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

package io.evitadb.utils;

import io.evitadb.dataType.ClassifierType;
import io.evitadb.exception.InvalidClassifierFormatException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.Locale;
import java.util.Map;

import static io.evitadb.test.TestTags.DATA_TYPE;
import static io.evitadb.test.TestTags.ENGINE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies that schema naming and classifier validation are independent of the JVM default locale.
 */
@DisplayName("Locale-independent naming contract tests")
@Tag(ENGINE)
@Tag(DATA_TYPE)
@Isolated("Changes the JVM default locale")
class LocaleIndependentNamingTest {

	/**
	 * Exercises case conversion and reserved classifier matching with Turkish casing rules as the JVM default.
	 */
	@Test
	@DisplayName("Should preserve ASCII naming and reserved classifiers under a Turkish default locale")
	void shouldPreserveAsciiNamesAndReservedClassifiersWhenDefaultLocaleIsTurkish() {
		final Locale originalLocale = Locale.getDefault();
		final Locale originalDisplayLocale = Locale.getDefault(Locale.Category.DISPLAY);
		final Locale originalFormatLocale = Locale.getDefault(Locale.Category.FORMAT);

		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			final String name = "PRICE_List";

			assertAll(
				() -> assertEquals("priceList", StringUtils.toCamelCase(name)),
				() -> assertEquals("PriceList", StringUtils.toPascalCase(name)),
				() -> assertEquals("price_list", StringUtils.toSnakeCase(name)),
				() -> assertEquals("PRICE_LIST", StringUtils.toUpperSnakeCase(name)),
				() -> assertEquals("price-list", StringUtils.toKebabCase(name)),
				() -> assertEquals(
					Map.of(
						NamingConvention.CAMEL_CASE, "priceList",
						NamingConvention.PASCAL_CASE, "PriceList",
						NamingConvention.SNAKE_CASE, "price_list",
						NamingConvention.UPPER_SNAKE_CASE, "PRICE_LIST",
						NamingConvention.KEBAB_CASE, "price-list"
					),
					NamingConvention.generate(name)
				),
				() -> assertThrows(
					InvalidClassifierFormatException.class,
					() -> ClassifierUtils.validateClassifierFormat(ClassifierType.ATTRIBUTE, "ATTRIBUTE_CONTENT")
				)
			);
		} finally {
			Locale.setDefault(originalLocale);
			Locale.setDefault(Locale.Category.DISPLAY, originalDisplayLocale);
			Locale.setDefault(Locale.Category.FORMAT, originalFormatLocale);
		}
	}
}
