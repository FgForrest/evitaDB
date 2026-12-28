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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;

import static io.evitadb.utils.ClassifierUtils.validateClassifierFormat;
import static io.evitadb.utils.ClassifierUtils.validateCollectionName;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.DATA_TYPE;

/**
 * Tests for {@link ClassifierUtils}
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@DisplayName("ClassifierUtils contract tests")
@Tag(ENGINE)
@Tag(DATA_TYPE)
class ClassifierUtilsTest {

	@Nested
	@DisplayName("Format validation tests")
	class FormatValidationTests {

		@Test
		@DisplayName("Should refuse national characters")
		void shouldRefuseNationalCharacters() {
			for (ClassifierType classifierType : ClassifierType.values()) {
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "Žlutý_kůňPěl-ódy"));
			}
		}

		@Test
		@DisplayName("Should have valid classifier format")
		void shouldHaveValidClassifierFormat() {
			for (ClassifierType classifierType : ClassifierType.values()) {
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "foobar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "fooBar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "fooBar09"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "f9ooBar09"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "foo-bar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "foo_bar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "FOO_BAR"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "FOO_BAR09"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "FOO_BAR_09"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "foo09Bar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "FBar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "Foo_Bar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "URLBar"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "fooB2C"));
				assertDoesNotThrow(() -> validateClassifierFormat(classifierType, "a".repeat(255)));
			}
		}

		@Test
		@DisplayName("Should not have valid classifier format")
		void shouldNotHaveValidClassifierFormat() {
			for (ClassifierType classifierType : ClassifierType.values()) {
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, ""));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "  "));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, " fooBar "));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "09fooBar"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "-foo-bar"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "_foo_bar"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "íáš"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "foo bar"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "foo:::bar-09_1.2/foo\\bar`20"));
				assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(classifierType, "b".repeat(256)));
			}
		}
	}

	@Nested
	@DisplayName("Keyword tests")
	class KeywordTests {

		/** Checks normalization, hash length and collection-only scope of the catalog constraint namespaces. */
		@Test
		@DisplayName("Reserves the hash-shaped collection names of catalog constraint types")
		void shouldReserveOnlyHashedConstraintCollectionNames() {
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName("headContainer0"));
			assertThrows(
				InvalidClassifierFormatException.class, () -> validateCollectionName("WRAPPER-OBJECT-273176DE57A3DC7B")
			);
			assertDoesNotThrow(() -> validateCollectionName("wrapperObjectCatalog"));
			assertDoesNotThrow(() -> validateCollectionName("wrapperObject0123456789abcdef0"));
			assertDoesNotThrow(() -> validateClassifierFormat(ClassifierType.ENTITY, "wrapperObject273176de57a3dc7b"));
		}

		/**
		 * Checks every hashed constraint container and wrapper prefix: bare or followed by up to 16 hex digits it is
		 * reserved in any spelling, while 17 digits exceed any hash the APIs publish.
		 *
		 * @param prefix hashed type prefix in one of the accepted classifier spellings
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"headContainer", "FILTER_CONTAINER", "order-container", "RequireContainer", "wrapper_object"
		})
		@DisplayName("Reserves every hashed constraint type prefix in any spelling")
		void shouldReserveEveryHashedConstraintTypePrefix(@Nonnull String prefix) {
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName(prefix));
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName(prefix + "7"));
			assertThrows(
				InvalidClassifierFormatException.class, () -> validateCollectionName(prefix + "0123456789abcdef")
			);
			assertDoesNotThrow(() -> validateCollectionName(prefix + "0123456789abcdef0"));
		}

		/** The type names reserved for collections stay valid for every other use of an entity type. */
		@Test
		@DisplayName("Reserves catalog API type names only where a collection is named")
		void shouldReserveCatalogApiTypeNamesOnlyForCollections() {
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName("currency"));
			assertDoesNotThrow(() -> validateClassifierFormat(ClassifierType.ENTITY, "currency"));
		}

		/** A separator between every letter of an acronym still publishes the acronym as the collection's type. */
		@Test
		@DisplayName("Reserves every spelling that publishes a built-in type name")
		void shouldReserveEverySpellingThatPublishesABuiltInType() {
			assertEquals("UUID", StringUtils.toPascalCase("u_u_i_d"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName("u_u_i_d"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName("u-u-i-d"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateCollectionName("U.U.I.D"));
		}

		@Test
		@DisplayName("Should not accept keywords")
		void shouldNotAcceptKeywords() {
			assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(ClassifierType.ATTRIBUTE, "primaryKey"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(ClassifierType.ATTRIBUTE, "PRIMARY_KEY"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(ClassifierType.ATTRIBUTE, "primary-key"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(ClassifierType.ATTRIBUTE, "primary_key"));
			assertThrows(InvalidClassifierFormatException.class, () -> validateClassifierFormat(ClassifierType.ATTRIBUTE, "PrimaryKey"));
		}
	}
}
