/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.api.requestResponse.schema.dto;

import java.math.BigDecimal;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedGlobalAttributeUniquenessType;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.NamingConvention;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import javax.annotation.Nonnull;
import java.util.Map;

import org.junit.jupiter.api.Tag;

import static java.math.BigDecimal.valueOf;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link GlobalAttributeSchema}.
 */
@DisplayName("GlobalAttributeSchema")
@Tag(CONTRACT)
@Tag(SCHEMA)
@Tag(ATTRIBUTE)
class GlobalAttributeSchemaTest {

	@Nested
	@DisplayName("Construction")
	class Construction {

		@Test
		@DisplayName("should build minimal schema")
		void shouldBuildMinimalSchema() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);

			assertEquals("code", schema.getName());
			assertSame(String.class, schema.getType());
			assertFalse(schema.isLocalized());
			assertFalse(schema.isUnique());
			assertFalse(schema.isUniqueGloballyInScope(Scope.LIVE));
		}

		@Test
		@DisplayName("should build schema with global uniqueness")
		void shouldBuildWithGlobalUniqueness() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"url", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
					)
				},
				new Scope[]{Scope.LIVE},
				null,
				null,
				null,
				false, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertTrue(schema.isUniqueGloballyInScope(Scope.LIVE));
			// global uniqueness implies collection-level uniqueness
			assertTrue(schema.isUniqueInScope(Scope.LIVE));
			assertTrue(schema.isUnique());
		}

		@Test
		@DisplayName("should accept custom name variants")
		void shouldAcceptCustomNameVariants() {
			final Map<NamingConvention, String> variants = NamingConvention.generate("globalCode");
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"globalCode", variants,
				null, null,
				null, null,
				EnumSet.noneOf(Scope.class),
				null,
				null,
				EnumSet.noneOf(Scope.class),
				false, false, false,
				String.class, null, 0,
				ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertEquals(
				variants.get(NamingConvention.CAMEL_CASE),
				schema.getNameVariant(NamingConvention.CAMEL_CASE)
			);
		}
	}

	@Nested
	@DisplayName("Global uniqueness queries")
	class GlobalUniquenessQueries {

		@Test
		@DisplayName("should report globally unique in specified scope")
		void shouldReportGloballyUnique() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"url", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
					)
				},
				null, null, null, null,
				false, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertTrue(schema.isUniqueGloballyInScope(Scope.LIVE));
			assertFalse(schema.isUniqueGloballyWithinLocaleInScope(Scope.LIVE));
			assertEquals(
				GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG,
				schema.getGlobalUniquenessType(Scope.LIVE)
			);
		}

		@Test
		@DisplayName("should report globally unique within locale")
		void shouldReportGloballyUniqueWithinLocale() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"slug", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE
					)
				},
				null, null, null, null,
				true, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertTrue(schema.isUniqueGloballyWithinLocaleInScope(Scope.LIVE));
			assertTrue(schema.isUniqueGloballyInScope(Scope.LIVE));
		}

		@Test
		@DisplayName("should return NOT_UNIQUE for unregistered scope")
		void shouldReturnNotUniqueForUnregisteredScope() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);

			assertEquals(GlobalAttributeUniquenessType.NOT_UNIQUE, schema.getGlobalUniquenessType(Scope.LIVE));
			assertFalse(schema.isUniqueGloballyInScope(Scope.ARCHIVED));
		}

		@Test
		@DisplayName("should default global uniqueness to NOT_UNIQUE")
		void shouldDefaultGlobalUniquenessToNotUnique() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);

			assertEquals(
				GlobalAttributeUniquenessType.NOT_UNIQUE,
				schema.getGlobalUniquenessType(Scope.DEFAULT_SCOPE)
			);
		}
	}

	@Nested
	@DisplayName("Uniqueness override behavior")
	class UniquenessOverrideBehavior {

		@Test
		@DisplayName("should override isUnique when globally unique")
		void shouldOverrideIsUniqueWhenGloballyUnique() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"url", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
					)
				},
				null, null, null, null,
				false, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			// isUnique() checks DEFAULT_SCOPE (=LIVE) for both local and global
			assertTrue(schema.isUnique());
		}

		@Test
		@DisplayName("should override isUniqueWithinLocale when globally unique within locale")
		void shouldOverrideIsUniqueWithinLocale() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"slug", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE
					)
				},
				null, null, null, null,
				true, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertTrue(schema.isUniqueWithinLocale());
		}

		@Test
		@DisplayName("should propagate global uniqueness to collection-level uniqueness")
		void shouldPropagateGlobalToCollectionUniqueness() {
			// When UNIQUE_WITHIN_CATALOG is set globally,
			// verifyAndAlterUniquenessTypes should also set
			// UNIQUE_WITHIN_COLLECTION at the local level
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"url", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
					)
				},
				null, null, null, null,
				false, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			assertEquals(AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION, schema.getUniquenessType(Scope.LIVE));
		}
	}

	@Nested
	@DisplayName("Static helpers")
	class StaticHelpers {

		@Test
		@DisplayName("should convert scoped global uniqueness array to map")
		void shouldConvertToGlobalUniquenessEnumMap() {
			final ScopedGlobalAttributeUniquenessType[] scoped = new ScopedGlobalAttributeUniquenessType[]{
				new ScopedGlobalAttributeUniquenessType(
					Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
				)
			};

			final EnumMap<Scope, GlobalAttributeUniquenessType> result =
				GlobalAttributeSchema.toGlobalUniquenessEnumMap(scoped);

			assertEquals(GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG, result.get(Scope.LIVE));
		}

		@Test
		@DisplayName("should return default NOT_UNIQUE map when null")
		void shouldReturnDefaultMapWhenNull() {
			final EnumMap<Scope, GlobalAttributeUniquenessType> result =
				GlobalAttributeSchema.toGlobalUniquenessEnumMap(null);

			assertEquals(GlobalAttributeUniquenessType.NOT_UNIQUE, result.get(Scope.DEFAULT_SCOPE));
		}
	}

	@Nested
	@DisplayName("Equals and hashCode")
	class EqualsAndHashCode {

		@Test
		@DisplayName("should be equal for same parameters")
		void shouldBeEqual() {
			final GlobalAttributeSchema a = GlobalAttributeSchema._internalBuild(
				"code", String.class, false, ConflictResolutionOverride.INHERITED, null
			);
			final GlobalAttributeSchema b = GlobalAttributeSchema._internalBuild(
				"code", String.class, false, ConflictResolutionOverride.INHERITED, null
			);

			assertEquals(a, b);
			assertEquals(a.hashCode(), b.hashCode());
		}

		@Test
		@DisplayName("should not equal EntityAttributeSchema")
		void shouldNotEqualEntityAttributeSchema() {
			final GlobalAttributeSchema global = GlobalAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);
			final EntityAttributeSchema entity = EntityAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);

			assertNotEquals(global, entity);
		}
	}

	@Nested
	@DisplayName("toString")
	class ToStringTests {

		@Test
		@DisplayName("should contain GlobalAttributeSchema prefix")
		void shouldContainPrefix() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"code", String.class, false,
				ConflictResolutionOverride.INHERITED,
				null
			);

			assertTrue(schema.toString().startsWith("GlobalAttributeSchema{"));
		}

		@Test
		@DisplayName("should format uniqueness entries, not Stream reference")
		void shouldFormatUniquenessEntries() {
			final GlobalAttributeSchema schema = GlobalAttributeSchema._internalBuild(
				"url", null, null,
				null,
				new ScopedGlobalAttributeUniquenessType[]{
					new ScopedGlobalAttributeUniquenessType(
						Scope.LIVE, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
					)
				},
				new Scope[]{Scope.LIVE},
				null,
				null,
				null,
				false, false, false,
				String.class, null,
				0, ConflictResolutionOverride.INHERITED,
				null,
				FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT,
				AttributeSchemaContract.DEFAULT_SEARCH_WEIGHT
			);

			final String result = schema.toString();

			assertFalse(result.contains("ReferencePipeline"), "toString must not contain Stream reference");
			assertTrue(result.contains("UNIQUE_WITHIN_CATALOG"), "toString should contain global uniqueness type");
		}
	}

	/** Normalization is immutable state participating in DTO equality, hashing and diagnostics. */
	@Test
	@DisplayName("Normalization participates in value semantics and is defensively copied")
	void shouldIncludeNormalizationInValueSemantics() {
		final List<AnalysisStep> steps = new ArrayList<>(List.of(lowercase()));
		final GlobalAttributeSchema normalized = GlobalAttributeSchema._internalBuild(
			"code", String.class, false, ConflictResolutionOverride.INHERITED, steps
		);
		steps.clear();
		final GlobalAttributeSchema equal = GlobalAttributeSchema._internalBuild(
			"code", String.class, false, ConflictResolutionOverride.INHERITED, List.of(lowercase())
		);
		final GlobalAttributeSchema different = GlobalAttributeSchema._internalBuild(
			"code", String.class, false, ConflictResolutionOverride.INHERITED, List.of(trim())
		);
		assertEquals(equal, normalized);
		assertEquals(equal.hashCode(), normalized.hashCode());
		assertNotEquals(different, normalized);
		assertThrows(UnsupportedOperationException.class, () -> normalized.getNormalization().clear());
		assertTrue(normalized.toString().contains("normalization=[lowercase]"));
	}

	/** Ranking weight participates in the value contract, with a canonical representation for zero. */
	@Test
	@Tag(FULLTEXT)
	void shouldIncludeSearchWeightInValueSemantics() {
		final GlobalAttributeSchema zero = schemaWithSearchWeight(valueOf(0));
		final GlobalAttributeSchema weighted = schemaWithSearchWeight(valueOf(2.5));
		assertNotEquals(zero, weighted);
		assertNotEquals(zero.hashCode(), weighted.hashCode());
		assertTrue(weighted.toString().contains("searchWeight=2.5"));
		final GlobalAttributeSchema negativeZero = schemaWithSearchWeight(valueOf(0));
		assertEquals(valueOf(0), negativeZero.getSearchWeight());
		assertEquals(zero, negativeZero);
		assertEquals(zero.hashCode(), negativeZero.hashCode());
	}

	/**
	 * Builds a DTO whose only variable setting is the ranking weight.
	 * @param weight decimal ranking contribution
	 * @return the schema carrying the normalized weight
	 */
	@Nonnull
	private static GlobalAttributeSchema schemaWithSearchWeight(@Nonnull BigDecimal weight) {
		return GlobalAttributeSchema._internalBuild(
			"code", null, null,
			(ScopedAttributeUniquenessType[]) null, null, null, null, null, null,
			false, false, false, String.class, null, 0, ConflictResolutionOverride.INHERITED, null,
			FulltextAnalyzerSchemaContract.TEXT, AttributeSchemaContract.DEFAULT_LENGTH_PIVOT, weight
		);
	}
}
