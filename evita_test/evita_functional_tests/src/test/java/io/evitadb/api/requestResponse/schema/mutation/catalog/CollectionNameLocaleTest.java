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

package io.evitadb.api.requestResponse.schema.mutation.catalog;

import io.evitadb.exception.InvalidClassifierFormatException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.Locale;

import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Checks collection names when the JVM default locale has different rules for letter I. */
@Isolated("Changes the JVM default locale")
@Tag(CONTRACT)
@Tag(SCHEMA)
@DisplayName("Collection name reservations under Turkish locale")
class CollectionNameLocaleTest {

	/**
	 * Checks both spellings so the regression detects a mismatch regardless of when the classifier initialized.
	 *
	 * @param destination spelling of a collection name reserved by the catalog APIs
	 */
	@ParameterizedTest
	@ValueSource(strings = {"text-matching-word-in-group", "TEXT-MATCHING-WORD-IN-GROUP"})
	@DisplayName("Rejects reserved destinations on create and rename")
	void shouldRejectReservedCollectionNamesUnderTurkishLocale(@Nonnull String destination) {
		final Locale defaultLocale = Locale.getDefault();
		final Locale displayLocale = Locale.getDefault(Locale.Category.DISPLAY);
		final Locale formatLocale = Locale.getDefault(Locale.Category.FORMAT);
		try {
			Locale.setDefault(Locale.forLanguageTag("tr-TR"));
			assertAll(
				() -> assertThrows(InvalidClassifierFormatException.class,
					() -> new CreateEntitySchemaMutation(destination), "create " + destination),
				() -> assertThrows(InvalidClassifierFormatException.class,
					() -> new ModifyEntitySchemaNameMutation("article", destination, false), "rename " + destination)
			);
		} finally {
			Locale.setDefault(defaultLocale);
			Locale.setDefault(Locale.Category.DISPLAY, displayLocale);
			Locale.setDefault(Locale.Category.FORMAT, formatLocale);
		}
	}
}
