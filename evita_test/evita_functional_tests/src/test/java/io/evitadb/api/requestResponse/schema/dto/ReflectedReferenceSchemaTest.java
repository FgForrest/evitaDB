/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedHistogramIndexDefinition;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedFacetedPartially;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.core.catalog.ReflectedReferenceBinder;
import io.evitadb.core.catalog.ReflectedReferenceBinder.BindingMode;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static java.math.BigDecimal.valueOf;
import static io.evitadb.api.requestResponse.schema.ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.REFERENCE;

/**
 * Tests for {@link ReflectedReferenceSchema}.
 */
@DisplayName("ReflectedReferenceSchema")
@Tag(CONTRACT)
@Tag(SCHEMA)
@Tag(REFERENCE)
class ReflectedReferenceSchemaTest {

	/**
	 * Creates a standard original {@link ReferenceSchema} to serve as the reflected reference
	 * target in binding tests.
	 *
	 * @return a {@link ReferenceSchema} for entity type "Product" with LIVE scope indexed and faceted
	 */
	@Nonnull
	private static ReferenceSchema createOriginalReference() {
		return ReferenceSchema._internalBuild(
			"productRef",
			NamingConvention.generate("productRef"),
			"Original description",
			"Original deprecation",
			Cardinality.ZERO_OR_MORE,
			"Product",
			Collections.emptyMap(),
			true,
			null,
			Collections.emptyMap(),
			false,
			Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
			ReferenceSchema.defaultIndexedComponents(
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
			),
			EnumSet.of(Scope.LIVE),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			ConflictResolutionOverride.INHERITED,
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	/**
	 * Creates an original {@link ReferenceSchema} with bucketed histogram configured in LIVE scope
	 * and a bucketedPartially expression to serve as the reflected reference target.
	 *
	 * @return a {@link ReferenceSchema} with bucketed LIVE and a bucketedPartially expression
	 */
	@Nonnull
	private static ReferenceSchema createOriginalReferenceWithBucketed() {
		final Expression bucketedPartiallyExpr = ExpressionFactory.parse("$active == 1");
		final EnumMap<Scope, Map<String, HistogramIndexDefinition>> bucketedMap = new EnumMap<>(Scope.class);
		bucketedMap.put(Scope.LIVE, Map.of("priceHist", HistogramIndexDefinition.of("priceHist", ExpressionFactory.parse("$price"))));
		return ReferenceSchema._internalBuild(
			"productRef",
			NamingConvention.generate("productRef"),
			"Original description",
			"Original deprecation",
			Cardinality.ZERO_OR_MORE,
			"Product",
			Collections.emptyMap(),
			true,
			null,
			Collections.emptyMap(),
			false,
			Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
			ReferenceSchema.defaultIndexedComponents(
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
			),
			EnumSet.of(Scope.LIVE),
			Collections.emptyMap(),
			bucketedMap,
			Map.of(Scope.LIVE, bucketedPartiallyExpr),
			Collections.emptyMap(),
			Collections.emptyMap(),
			ConflictResolutionOverride.INHERITED,
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	/**
	 * Creates a {@link ReferenceSchema} with the given attributes to serve as
	 * the reflected reference target in attribute inheritance tests.
	 *
	 * @param attributes the attribute schemas to include
	 * @return a {@link ReferenceSchema} with the given attributes
	 */
	private static ReferenceSchema createOriginalReferenceWithAttributes(
		Map<String, AttributeSchemaContract> attributes
	) {
		return ReferenceSchema._internalBuild(
			"productRef",
			NamingConvention.generate("productRef"),
			null, null,
			Cardinality.ZERO_OR_MORE,
			"Product",
			Collections.emptyMap(),
			true,
			null,
			Collections.emptyMap(),
			false,
			Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
			ReferenceSchema.defaultIndexedComponents(
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
			),
			Collections.emptySet(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			attributes,
			Collections.emptyMap(),
			ConflictResolutionOverride.INHERITED,
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	/**
	 * Creates a simple {@link AttributeSchema} with the given name and type.
	 *
	 * @param name the attribute name
	 * @param type the attribute type
	 * @return a new {@link AttributeSchema}
	 */
	private static AttributeSchema createAttribute(String name, Class<? extends Serializable> type) {
		return AttributeSchema._internalBuild(name, type, false, ConflictResolutionOverride.INHERITED, null);
	}

	/** Exercises effective inherited values and the stored and live binding rules. */
	@Nested
	@DisplayName("Binding inherited settings")
	class Binding {
		/** Compares every inheritable setting, including the two group name lookup methods. */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Resolves managed and unmanaged group variants with the other inherited values")
		void shouldResolveInheritedValues(boolean managedGroup) {
			final EntitySchema group = EntitySchema._internalBuild("categoryGroup");
			final Function<String, EntitySchemaContract> lookup = name -> {
				assertEquals(group.getName(), name);
				assertTrue(managedGroup, "An unmanaged group must use its recorded variants");
				return group;
			};
			final ReferenceSchema source = createBindingSource(
				group, managedGroup, Map.of(
					Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
					Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING
				), true
			);
			final ReflectedReferenceSchema reflection = createBindingReflection(
				"reflected", "Product", source.getName(), "excluded"
			).withReferencedSchema(source);

			assertAll(
				() -> assertEquals(source.getDescription(), reflection.getDescription()),
				() -> assertEquals(source.getDeprecationNotice(), reflection.getDeprecationNotice()),
				() -> assertEquals(source.getCardinality(), reflection.getCardinality()),
				() -> assertEquals(source.getIndexedInScopes(), reflection.getIndexedInScopes()),
				() -> assertEquals(source.getReferenceIndexTypeInScopes(), reflection.getReferenceIndexTypeInScopes()),
				() -> assertEquals(source.getIndexedComponentsInScopes(), reflection.getIndexedComponentsInScopes()),
				() -> assertEquals(source.getFacetedInScopes(), reflection.getFacetedInScopes()),
				() -> assertEquals(source.getFacetedPartiallyInScopes(), reflection.getFacetedPartiallyInScopes()),
				() -> assertEquals(Map.of("included", source.getAttribute("included").orElseThrow()),
					reflection.getAttributes()),
				() -> assertEquals(source.getReferencedGroupType(), reflection.getReferencedGroupType()),
				() -> assertEquals(source.isReferencedGroupTypeManaged(), reflection.isReferencedGroupTypeManaged()),
				() -> assertEquals(
					source.getGroupTypeNameVariants(lookup), reflection.getGroupTypeNameVariants(lookup)
				),
				() -> {
					for (final NamingConvention convention : NamingConvention.values()) {
						assertEquals(source.getReferencedGroupTypeNameVariant(convention, lookup),
							reflection.getReferencedGroupTypeNameVariant(convention, lookup), convention.name());
					}
				}
			);
		}

		/** Checks that a source with directional partial facets requires an explicit reflected facet declaration. */
		@Test
		@DisplayName("Keeps a directional partial facet expression explicit")
		void shouldKeepExplicitPartialFacetExpressionWhenBinding() {
			final EntitySchema group = EntitySchema._internalBuild("categoryGroup");
			final Map<Scope, ReferenceIndexType> indexed = Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING);
			final Expression sourceExpression = ExpressionFactory.parse("$reference.referencedEntity.pk == 1");
			final ReferenceSchema source = ReferenceSchema._internalBuild(
				"productRef", NamingConvention.generate("productRef"), null, null, Cardinality.ZERO_OR_MORE,
				"Category", Map.of(), true, group.getName(), Map.of(), true,
				indexed, ReferenceSchema.defaultIndexedComponents(indexed), Set.of(Scope.LIVE),
				Map.of(Scope.LIVE, sourceExpression), Map.of(), Map.of(), Map.of(), Map.of(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			final ReflectedReferenceSchema inherited = createFullyInheritingReflectedReference(Map.of());
			final Expression localExpression = ExpressionFactory.parse("$reference.referencedEntity.pk == 2");
			final ReflectedReferenceSchema explicit = (ReflectedReferenceSchema) inherited.withFaceted(
				new Scope[]{Scope.LIVE}
			);

			final InvalidSchemaMutationException refusal = assertThrows(
				InvalidSchemaMutationException.class, () -> inherited.withReferencedSchema(source)
			);
			assertTrue(
				refusal.getMessage().contains("`reflected`") &&
					refusal.getMessage().contains("cannot inherit faceted settings"),
				refusal::getMessage
			);

			assertEquals(
				Map.of(Scope.LIVE, localExpression),
				explicit.withFacetedPartially(Map.of(Scope.LIVE, localExpression))
					.withReferencedSchema(source).getFacetedPartiallyInScopes()
			);
		}

		/** Checks that plain binding preserves a stored indexed scope with no components. */
		@Test
		@DisplayName("Leaves a stored scope without components under plain binding")
		void shouldLeaveStoredEmptyScopeWithoutComponents() {
			final ReferenceSchema source = createEmptyBindingSource(Scope.LIVE);
			final ReflectedReferenceSchema bound = createReflectionWithExplicitEmptyComponents()
				.withReferencedSchema(source);
			assertTrue(bound.isIndexedInScope(Scope.LIVE));
			assertEquals(Set.of(), bound.getIndexedComponents(Scope.LIVE));
		}

		/** Checks that a live rebind fills only a scope the already bound reflection gains. */
		@Test
		@DisplayName("Fills only newly gained scopes during live rebinding")
		void shouldFillOnlyNewlyGainedScopes() {
			final ReflectedReferenceSchema bound = createReflectionWithExplicitEmptyComponents()
				.withReferencedSchema(createEmptyBindingSource(Scope.LIVE));
			final ReflectedReferenceSchema rebound = bound.withReferencedSchemaAfterSchemaChange(
				createEmptyBindingSource(Scope.LIVE, Scope.ARCHIVED)
			);
			assertTrue(rebound.isIndexedInScope(Scope.LIVE));
			assertTrue(rebound.isIndexedInScope(Scope.ARCHIVED));
			assertEquals(Set.of(), rebound.getIndexedComponents(Scope.LIVE));
			assertEquals(
				Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY), rebound.getIndexedComponents(Scope.ARCHIVED)
			);
		}

		/** Compares both binding methods on a source relabel that retains all its indexed scopes. */
		@Test
		@DisplayName("Agrees across both bindings for a scope-preserving source relabel")
		void shouldBindScopePreservingRelabelTheSameWay() {
			final ReferenceSchema source = createEmptyBindingSource(Scope.LIVE);
			final ReflectedReferenceSchema bound = createReflectionWithExplicitEmptyComponents()
				.withReferencedSchema(source);
			final ReferenceSchemaContract renamed = source.withUpdatedReferencedGroupType("labelGroup");
			final ReflectedReferenceSchema plain = bound.withReferencedSchema(renamed);
			final ReflectedReferenceSchema live = bound.withReferencedSchemaAfterSchemaChange(renamed);
			assertEquals(plain, live);
			// DTO equality excludes inherited values, so compare the effective values too.
			assertEquals(plain.getIndexedComponentsInScopes(), live.getIndexedComponentsInScopes());
			assertEquals(plain.getReferencedGroupType(), live.getReferencedGroupType());
		}

		/** Checks that live binding of a new reflection fills every indexed scope with defaults. */
		@Test
		@DisplayName("Fills every indexed scope of a new live reflection")
		void shouldFillEveryIndexedScopeForNewReflection() {
			final ReflectedReferenceSchema bound = createReflectionWithExplicitEmptyComponents()
				.withReferencedSchemaAfterSchemaChange(createEmptyBindingSource(Scope.LIVE, Scope.ARCHIVED));
			for (final Scope scope : Scope.values()) {
				assertEquals(Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY), bound.getIndexedComponents(scope));
			}
		}

		/** Builds a source with inheritance inputs, or with indexed scopes deliberately missing components. */
		@Nonnull
		private static ReferenceSchema createBindingSource(
			@Nonnull EntitySchema group,
			boolean managedGroup,
			@Nonnull Map<Scope, ReferenceIndexType> indexed,
			boolean complete
		) {
			return ReferenceSchema._internalBuild(
				"productRef", NamingConvention.generate("productRef"), "Original description", "Original deprecation",
				Cardinality.ONE_OR_MORE, "Category", Map.of(), true,
				group.getName(), managedGroup ? Map.of() : group.getNameVariants(), managedGroup,
				indexed, complete ? ReferenceSchema.defaultIndexedComponents(indexed) : Map.of(),
				complete ? Set.of(Scope.LIVE) : Set.of(), Map.of(), Map.of(), Map.of(),
				Map.of("included", createAttribute("included", String.class),
					"excluded", createAttribute("excluded", String.class)),
				Map.of(), ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
		}

		/** Creates a reflection with inherited scopes and an explicitly empty component declaration. */
		@Nonnull
		private static ReflectedReferenceSchema createReflectionWithExplicitEmptyComponents() {
			return (ReflectedReferenceSchema) createFullyInheritingReflectedReference(Map.of())
				.withIndexedComponents(ScopedReferenceIndexedComponents.EMPTY);
		}

		/** Builds a source with indexed scopes and no components, as could be read from storage. */
		@Nonnull
		private static ReferenceSchema createEmptyBindingSource(@Nonnull Scope... scopes) {
			final Map<Scope, ReferenceIndexType> indexed = new EnumMap<>(Scope.class);
			for (final Scope scope : scopes) {
				indexed.put(scope, ReferenceIndexType.FOR_FILTERING);
			}
			return createBindingSource(EntitySchema._internalBuild("categoryGroup"), true, indexed, false);
		}
	}

	/** Exercises the binder's choice of reflections to rebind and its binding modes with real schemas. */
	@Nested
	@DisplayName("Selecting reflections to bind")
	class BinderDecisions {
		/** Preserves the schema instance when the current source is a different object of equal value. */
		@Test
		@DisplayName("Keeps the same schema with an equal source")
		void shouldKeepSchemaWhenSourceIsEqual() {
			final ReferenceSchema previous = createOriginalReference();
			final ReferenceSchema current = createOriginalReference();
			assertNotSame(previous, current);
			assertEquals(previous, current);
			final EntitySchema schema = ownerWithBinding(createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(previous));
			assertSame(schema, bind(schema, Map.of("Product", schemaWith("Product", current)), Set.of()));
		}

		/** Refreshes inheritance after the source changes value. */
		@Test
		@DisplayName("Rebinds when the source changes")
		void shouldRebindChangedSource() {
			final EntitySchema schema = ownerWithBinding(createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(createOriginalReference()));
			final ReferenceSchema current = createOriginalReferenceWithAttributes(
				Map.of("visible", createAttribute("visible", Boolean.class))
			);
			final EntitySchema rebound = bind(schema, Map.of("Product", schemaWith("Product", current)), Set.of());
			assertNotSame(schema, rebound);
			assertEquals(current.getAttributes(), rebound.getReferenceOrThrowException("reflected").getAttributes());
		}

		/** Refreshes an addressed reflection even when nothing in its bound source changed. */
		@Test
		@DisplayName("Rebinds an addressed reflection with an equal source")
		void shouldRebindAddressedReflectionWithEqualSource() {
			final ReferenceSchema source = createOriginalReference();
			final EntitySchema schema = ownerWithBinding(createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(source));
			final Map<String, EntitySchema> lookup = Map.of("Product", schemaWith("Product", source));
			assertAll(
				() -> assertSame(schema, bind(schema, lookup, Set.of("otherReference"))),
				() -> assertNotSame(schema, bind(schema, lookup, Set.of("reflected")))
			);
		}

		/** Refreshes a reflection whose source reference is addressed by the change, even with an equal source. */
		@Test
		@DisplayName("Rebinds a reflection whose source reference is addressed")
		void shouldRebindWhenSourceSideReferenceIsAddressed() {
			final ReferenceSchema source = createOriginalReference();
			final EntitySchema schema = ownerWithBinding(createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(source));
			final Map<String, EntitySchema> lookup = Map.of("Product", schemaWith("Product", source));

			assertAll(
				() -> assertSame(schema, bind(
					schema, lookup, BindingMode.STORED_STATE, Map.of("Product", Set.of("otherReference"))
				)),
				() -> assertNotSame(schema, bind(
					schema, lookup, BindingMode.STORED_STATE, Map.of("Product", Set.of("productRef"))
				))
			);
		}

		/** Fills components only in the scope a bound reflection gains during a live change, unlike stored binding. */
		@Test
		@DisplayName("Fills a newly gained scope only when binding a live change")
		void shouldFillDefaultComponentsWhenBindingLiveChange() {
			final EntitySchema schema = ownerWithBinding(Binding.createReflectionWithExplicitEmptyComponents()
				.withReferencedSchema(Binding.createEmptyBindingSource(Scope.LIVE)));
			final Map<String, EntitySchema> lookup = Map.of(
				"Product", schemaWith("Product", Binding.createEmptyBindingSource(Scope.LIVE, Scope.ARCHIVED))
			);

			final ReferenceSchemaContract live = bind(schema, lookup, BindingMode.LIVE_CHANGE, Map.of())
				.getReferenceOrThrowException("reflected");
			final ReferenceSchemaContract stored = bind(schema, lookup, BindingMode.STORED_STATE, Map.of())
				.getReferenceOrThrowException("reflected");

			assertAll(
				() -> assertEquals(Set.of(), live.getIndexedComponents(Scope.LIVE)),
				() -> assertEquals(
					Set.of(ReferenceIndexedComponents.REFERENCED_ENTITY), live.getIndexedComponents(Scope.ARCHIVED)
				),
				() -> assertTrue(stored.isIndexedInScope(Scope.ARCHIVED)),
				() -> assertEquals(Set.of(), stored.getIndexedComponents(Scope.ARCHIVED))
			);
		}

		/** Binds a self-reflection against its own owner, which the lookup of other collections need not hold. */
		@Test
		@DisplayName("Resolves a self-reflection against the owner schema")
		void shouldResolveSelfReferenceAgainstTheOwnerSchema() {
			final ReferenceSchema source = createOriginalReference();
			final EntitySchema schema = schemaWith(
				"Product", source, createFullyInheritingReflectedReference(Map.of())
			);

			final EntitySchema bound = ReflectedReferenceBinder.bind(
				schema, name -> fail("A self-reflection must not look up `" + name + "`"), BindingMode.STORED_STATE,
				Map.of()
			);

			final ReflectedReferenceSchema reflection =
				(ReflectedReferenceSchema) bound.getReferenceOrThrowException("reflected");
			assertTrue(reflection.isReflectedReferenceAvailable());
			assertEquals(source.getDescription(), reflection.getDescription());
		}

		/** Replaces only the reflection whose source changed and keeps every other reference instance. */
		@Test
		@DisplayName("Rebinds only the reflections whose source changed")
		void shouldRebindOnlyTheReflectionsThatChanged() {
			final EntitySchema schema = schemaWith(
				"Category",
				createOriginalReference(),
				createFullyInheritingReflectedReference(Map.of()).withReferencedSchema(createOriginalReference()),
				createBindingReflection("stable", "Brand", "productRef").withReferencedSchema(createOriginalReference())
			);
			final Map<String, EntitySchema> lookup = Map.of(
				"Product", schemaWith("Product", createOriginalReferenceWithAttributes(
					Map.of("visible", createAttribute("visible", Boolean.class))
				)),
				"Brand", schemaWith("Brand", createOriginalReference())
			);

			final EntitySchema rebound = bind(schema, lookup, Set.of());

			assertAll(
				() -> assertNotSame(
					schema.getReferenceOrThrowException("reflected"), rebound.getReferenceOrThrowException("reflected")
				),
				() -> assertSame(
					schema.getReferenceOrThrowException("stable"), rebound.getReferenceOrThrowException("stable")
				),
				() -> assertSame(
					schema.getReferenceOrThrowException("productRef"),
					rebound.getReferenceOrThrowException("productRef")
				)
			);
		}

		/** Resolves a reflection restored without a bound source. */
		@Test
		@DisplayName("Resolves an unbound reflection")
		void shouldBindUnboundReflection() {
			final EntitySchema schema = ownerWithBinding(createFullyInheritingReflectedReference(Map.of()));
			final EntitySchema bound = bind(
				schema, Map.of("Product", schemaWith("Product", createOriginalReference())), Set.of()
			);
			assertNotSame(schema, bound);
			assertTrue(((ReflectedReferenceSchema) bound.getReferenceOrThrowException("reflected"))
				.isReflectedReferenceAvailable());
		}

		/** Traverses a legacy chain even when its intermediate reflection has an outdated bound source. */
		@Test
		@DisplayName("Resolves through a stale intermediate reflection")
		void shouldRebindThroughStaleIntermediate() {
			final ReferenceSchema previous = createOriginalReference();
			final ReferenceSchema current = createOriginalReferenceWithAttributes(
				Map.of("visible", createAttribute("visible", Boolean.class))
			);
			final ReflectedReferenceSchema middle = createBindingReflection("middle", "Product", "productRef")
				.withReferencedSchema(previous);
			final EntitySchema owner = ownerWithBinding(
				createBindingReflection("reflected", "Middle", "middle").withReferencedSchema(middle)
			);
			final Map<String, EntitySchema> lookup = Map.of(
				"Product", schemaWith("Product", current), "Middle", schemaWith("Middle", middle)
			);
			final EntitySchema rebound = bind(owner, lookup, Set.of());
			assertNotSame(owner, rebound);
			assertEquals(current.getAttributes(), rebound.getReferenceOrThrowException("reflected").getAttributes());
		}

		/** Leaves a reflection unchanged when walking its declarations reaches a cycle. */
		@Test
		@DisplayName("Keeps the schema when the source chain contains a cycle")
		void shouldLeaveCycleUnchanged() {
			final EntitySchema schema = ownerWithBinding(createBindingReflection("reflected", "Middle", "middle"));
			final EntitySchema middle = schemaWith(
				"Middle", createBindingReflection("middle", "Category", "reflected")
			);
			assertSame(schema, bind(schema, Map.of("Middle", middle, "Category", schema), Set.of()));
		}

		/** Preserves the schema for a missing collection or a missing reference in an existing collection. */
		@Test
		@DisplayName("Keeps the schema when the source is missing")
		void shouldLeaveMissingSourceUnchanged() {
			final EntitySchema bound = ownerWithBinding(createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(createOriginalReference()));
			assertSame(bound, bind(bound, Map.of(), Set.of()));
			assertSame(bound, bind(bound, Map.of("Product", EntitySchema._internalBuild("Product")), Set.of()));
		}

		/** Exercises the main stored schema entry point with references addressed in the owner schema only. */
		@Nonnull
		private static EntitySchema bind(
			@Nonnull EntitySchema schema, @Nonnull Map<String, EntitySchema> lookup, @Nonnull Set<String> addressed
		) {
			return bind(schema, lookup, BindingMode.STORED_STATE, Map.of(schema.getName(), addressed));
		}

		/** Exercises the binder entry point with the given mode and references addressed in any schema. */
		@Nonnull
		private static EntitySchema bind(
			@Nonnull EntitySchema schema,
			@Nonnull Map<String, EntitySchema> lookup,
			@Nonnull BindingMode bindingMode,
			@Nonnull Map<String, Set<String>> addressed
		) {
			return ReflectedReferenceBinder.bind(
				schema, name -> Optional.ofNullable(lookup.get(name)), bindingMode, addressed
			);
		}

		/** Holds the reflection under test in its owner schema. */
		@Nonnull
		private static EntitySchema ownerWithBinding(@Nonnull ReflectedReferenceSchema reference) {
			return schemaWith("Category", reference);
		}

		/** Creates an entity schema containing the supplied references. */
		@Nonnull
		private static EntitySchema schemaWith(@Nonnull String name, @Nonnull ReferenceSchemaContract... references) {
			final Map<String, ReferenceSchemaContract> referencesByName =
				CollectionUtils.createHashMap(references.length);
			for (final ReferenceSchemaContract reference : references) {
				referencesByName.put(reference.getName(), reference);
			}
			return EntitySchema._internalBuild(
				1, name, NamingConvention.generate(name), null, null, null,
				true, false, null, false, (Set<Scope>) null, 2, Set.of(), Set.of(),
				Map.of(), Map.of(), referencesByName, EnumSet.allOf(EvolutionMode.class), Map.of()
			);
		}
	}

	/** Declares a reflection with all settings inherited and the supplied attributes excluded. */
	@Nonnull
	private static ReflectedReferenceSchema createBindingReflection(
		@Nonnull String name, @Nonnull String sourceOwner, @Nonnull String sourceReference,
		@Nonnull String... excludedAttributes
	) {
		return ReflectedReferenceSchema._internalBuild(
			name, null, null, sourceOwner, sourceReference, null, null, null, null, null, null, null,
			Map.of(), Map.of(), AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, excludedAttributes,
			null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	@Nested
	@DisplayName("Construction")
	class Construction {

		@Test
		@DisplayName("should build minimal reflected reference schema")
		void shouldBuildMinimalSchema() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertEquals("reflected", schema.getName());
			assertEquals("Brand", schema.getReferencedEntityType());
			assertEquals("brandRef", schema.getReflectedReferenceName());
			assertTrue(schema.isDescriptionInherited());
			assertTrue(schema.isDeprecatedInherited());
			assertTrue(schema.isCardinalityInherited());
			assertTrue(schema.isIndexedInherited());
			assertTrue(schema.isFacetedInherited());
			assertEquals(
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				schema.getAttributesInheritanceBehavior()
			);
			assertEquals(0, schema.getAttributeInheritanceFilter().length);
			assertFalse(schema.isReflectedReferenceAvailable());
		}

		@Test
		@DisplayName("should build with explicit properties")
		void shouldBuildWithExplicitProperties() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"Explicit description",
				"Deprecated",
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				new Scope[]{Scope.LIVE},
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{"excluded"},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isDescriptionInherited());
			assertFalse(schema.isDeprecatedInherited());
			assertFalse(schema.isCardinalityInherited());
			assertFalse(schema.isIndexedInherited());
			assertFalse(schema.isFacetedInherited());
			assertEquals("Explicit description", schema.getDescription());
			assertEquals("Deprecated", schema.getDeprecationNotice());
			assertEquals(Cardinality.ZERO_OR_ONE, schema.getCardinality());
			assertTrue(schema.isIndexedInScope(Scope.LIVE));
			assertTrue(schema.isFacetedInScope(Scope.LIVE));
			assertEquals(
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				schema.getAttributesInheritanceBehavior()
			);
			assertArrayEquals(new String[]{"excluded"}, schema.getAttributeInheritanceFilter());
		}

		@Test
		@DisplayName("should build with all inheritance flags via full constructor")
		void shouldBuildWithAllInheritanceFlags() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Brand",
				NamingConvention.generate("Brand"),
				null,
				Collections.emptyMap(),
				false,
				"brandRef",
				null,
				null,
				null,
				null,
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				true,  // descriptionInherited
				true,  // deprecatedInherited
				true,  // cardinalityInherited
				true,  // indexedInherited
				true,  // indexedComponentsInherited
				true,  // facetedInherited
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null,  // no reflected reference
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isDescriptionInherited());
			assertTrue(schema.isDeprecatedInherited());
			assertTrue(schema.isCardinalityInherited());
			assertTrue(schema.isIndexedInherited());
			assertTrue(schema.isIndexedComponentsInherited());
			assertTrue(schema.isFacetedInherited());
		}
	}

	@Nested
	@DisplayName("Inheritance flags")
	class InheritanceFlags {

		@Test
		@DisplayName("should mark description inherited when null")
		void shouldMarkDescriptionInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null,  // description null => inherited
				null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isDescriptionInherited());
		}

		@Test
		@DisplayName("should mark description explicit when provided")
		void shouldMarkDescriptionExplicitWhenProvided() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"My description",
				null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isDescriptionInherited());
		}

		@Test
		@DisplayName("should mark cardinality inherited when null")
		void shouldMarkCardinalityInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				null,  // cardinality null => inherited
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isCardinalityInherited());
		}

		@Test
		@DisplayName("should mark indexed inherited when null")
		void shouldMarkIndexedInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				null,  // indexed null => inherited
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isIndexedInherited());
		}

		@Test
		@DisplayName("should mark faceted inherited when null")
		void shouldMarkFacetedInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				null,  // faceted null => inherited
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isFacetedInherited());
		}

		@Test
		@DisplayName("should mark indexed components inherited when both indexed and components null")
		void shouldMarkIndexedComponentsInheritedWhenNull() {
			// indexed components are only inherited when indexed scopes are also inherited (both null)
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				null,  // indexed scopes null => inherited
				null,  // indexed components null => inherited (because indexed scopes are also null)
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isIndexedComponentsInherited());
		}
	}

	@Nested
	@DisplayName("Accessor guards")
	class AccessorGuards {

		@Test
		@DisplayName("should throw when description inherited and no reflected reference")
		void shouldThrowWhenDescriptionInheritedAndNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isDescriptionInherited());
			assertThrows(Exception.class, schema::getDescription);
		}

		@Test
		@DisplayName("should throw when deprecation inherited and no reflected reference")
		void shouldThrowWhenDeprecationInheritedAndNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isDeprecatedInherited());
			assertThrows(Exception.class, schema::getDeprecationNotice);
		}

		@Test
		@DisplayName("should throw when cardinality inherited and no reflected reference")
		void shouldThrowWhenCardinalityInheritedAndNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isCardinalityInherited());
			assertThrows(Exception.class, schema::getCardinality);
		}

		@Test
		@DisplayName("should throw when group type accessed without reflected reference")
		void shouldThrowWhenGroupTypeAccessedWithoutReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// getReferencedGroupType always requires reflected reference
			assertThrows(Exception.class, schema::getReferencedGroupType);
		}

		@Test
		@DisplayName("should throw when indexed inherited and no reflected reference")
		void shouldThrowWhenIndexedInheritedAndNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isIndexedInherited());
			assertThrows(Exception.class, () -> schema.isIndexedInScope(Scope.LIVE));
		}

		@Test
		@DisplayName("should throw when faceted inherited and no reflected reference")
		void shouldThrowWhenFacetedInheritedAndNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isFacetedInherited());
			assertThrows(Exception.class, () -> schema.isFacetedInScope(Scope.LIVE));
		}

		@Test
		@DisplayName("should throw when attributes inherited and no reflected reference")
		void shouldThrowWhenAttributesInheritedAndNoReflectedRef() {
			// INHERIT_ALL_EXCEPT with non-empty filter requires reflected reference
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertThrows(Exception.class, schema::getAttributes);
		}

		@Test
		@DisplayName("should not throw for attributes when INHERIT_ONLY_SPECIFIED with empty filter")
		void shouldNotThrowForAttributesWhenInheritOnlySpecifiedEmpty() {
			// INHERIT_ONLY_SPECIFIED with empty filter effectively means no inheritance
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Should not throw because no attributes are actually inherited
			assertNotNull(schema.getAttributes());
			assertTrue(schema.getAttributes().isEmpty());
		}
	}

	@Nested
	@DisplayName("WithReferencedSchema")
	class WithReferencedSchemaTests {

		@Test
		@DisplayName("should inherit description from original reference")
		void shouldInheritDescriptionFromOriginal() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null,  // description inherited
				null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null,
				null,
				null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			assertEquals("Original description", bound.getDescription());
			assertTrue(bound.isDescriptionInherited());
			assertTrue(bound.isReflectedReferenceAvailable());
		}

		@Test
		@DisplayName("should inherit cardinality from original reference")
		void shouldInheritCardinalityFromOriginal() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				null,  // cardinality inherited
				null,
				null,
				null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			assertEquals(Cardinality.ZERO_OR_MORE, bound.getCardinality());
			assertTrue(bound.isCardinalityInherited());
		}

		@Test
		@DisplayName("should inherit indexed scopes from original reference")
		void shouldInheritIndexedScopesFromOriginal() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null,  // indexed inherited
				null,
				null,  // faceted inherited
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			assertTrue(bound.isIndexedInScope(Scope.LIVE));
			assertFalse(bound.isIndexedInScope(Scope.ARCHIVED));
			assertTrue(bound.isIndexedInherited());
		}

		@Test
		@DisplayName("should keep explicit values when not inherited")
		void shouldKeepExplicitValuesWhenNotInherited() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"My own description",  // explicit
				"My own deprecation",  // explicit
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,  // explicit
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			// explicit values should be preserved
			assertEquals("My own description", bound.getDescription());
			assertEquals("My own deprecation", bound.getDeprecationNotice());
			assertEquals(Cardinality.ZERO_OR_ONE, bound.getCardinality());
			assertFalse(bound.isDescriptionInherited());
			assertFalse(bound.isDeprecatedInherited());
			assertFalse(bound.isCardinalityInherited());
		}

		@Test
		@DisplayName("should merge attributes from original reference")
		void shouldMergeAttributesFromOriginal() {
			final AttributeSchema ownAttr = createAttribute("ownAttr", String.class);
			final AttributeSchema inheritedAttr = createAttribute("inheritedAttr", Integer.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Map.of("ownAttr", ownAttr),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("inheritedAttr", inheritedAttr)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			final Map<String, AttributeSchemaContract> allAttrs = bound.getAttributes();
			assertEquals(2, allAttrs.size());
			assertTrue(allAttrs.containsKey("ownAttr"));
			assertTrue(allAttrs.containsKey("inheritedAttr"));
		}
	}

	@Nested
	@DisplayName("Attribute inheritance")
	class AttributeInheritanceTests {

		@Test
		@DisplayName("should inherit only specified attributes")
		void shouldInheritOnlySpecifiedAttributes() {
			final AttributeSchema attrA = createAttribute("attrA", String.class);
			final AttributeSchema attrB = createAttribute("attrB", Integer.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				new String[]{"attrA"},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("attrA", attrA, "attrB", attrB)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			final Map<String, AttributeSchemaContract> allAttrs = bound.getAttributes();
			assertEquals(1, allAttrs.size());
			assertTrue(allAttrs.containsKey("attrA"));
			assertFalse(allAttrs.containsKey("attrB"));
		}

		@Test
		@DisplayName("should inherit all except specified attributes")
		void shouldInheritAllExceptSpecified() {
			final AttributeSchema attrA = createAttribute("attrA", String.class);
			final AttributeSchema attrB = createAttribute("attrB", Integer.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{"attrB"},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("attrA", attrA, "attrB", attrB)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			final Map<String, AttributeSchemaContract> allAttrs = bound.getAttributes();
			assertEquals(1, allAttrs.size());
			assertTrue(allAttrs.containsKey("attrA"));
			assertFalse(allAttrs.containsKey("attrB"));
		}

		@Test
		@DisplayName("should return declared attributes only")
		void shouldReturnDeclaredAttributesOnly() {
			final AttributeSchema ownAttr = createAttribute("ownAttr", String.class);
			final AttributeSchema inheritedAttr = createAttribute("inheritedAttr", Integer.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Map.of("ownAttr", ownAttr),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("inheritedAttr", inheritedAttr)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			// getDeclaredAttributes should exclude inherited ones
			final Map<String, AttributeSchemaContract> declared = bound.getDeclaredAttributes();
			assertEquals(1, declared.size());
			assertTrue(declared.containsKey("ownAttr"));
			assertFalse(declared.containsKey("inheritedAttr"));
		}

		@Test
		@DisplayName("should return declared sortable compounds only")
		void shouldReturnDeclaredSortableCompoundsOnly() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			// with no inherited sortable compounds, declared should match all
			final Map<String, SortableAttributeCompoundSchemaContract> declared =
				bound.getDeclaredSortableAttributeCompounds();
			assertTrue(declared.isEmpty());
		}

		@Test
		@DisplayName("should invert Predecessor types on inherited attributes")
		void shouldInvertPredecessorTypes() {
			final AttributeSchema predecessorAttr = createAttribute("ordering", Predecessor.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				new String[]{},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("ordering", predecessorAttr)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			final AttributeSchemaContract inheritedOrdering = bound.getAttributes().get("ordering");
			assertNotNull(inheritedOrdering);
			// Predecessor should be inverted to ReferencedEntityPredecessor
			assertSame(ReferencedEntityPredecessor.class, inheritedOrdering.getPlainType());
		}
	}

	@Nested
	@DisplayName("With-copy methods")
	class WithCopyMethods {

		@Test
		@DisplayName("should set description inherited when null")
		void shouldSetDescriptionInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"Some description",
				null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isDescriptionInherited());

			final ReflectedReferenceSchemaContract updated =
				schema.withDescription(null);

			assertTrue(updated.isDescriptionInherited());
		}

		@Test
		@DisplayName("should set description explicit when provided")
		void shouldSetDescriptionExplicitWhenProvided() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertTrue(schema.isDescriptionInherited());

			final ReflectedReferenceSchemaContract updated =
				schema.withDescription("Explicit");

			assertFalse(updated.isDescriptionInherited());
		}

		@Test
		@DisplayName("should set cardinality inherited when null")
		void shouldSetCardinalityInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isCardinalityInherited());

			final ReflectedReferenceSchemaContract updated =
				schema.withCardinality(null);

			assertTrue(updated.isCardinalityInherited());
		}

		@Test
		@DisplayName("should set indexed inherited when null")
		void shouldSetIndexedInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isIndexedInherited());

			final ReflectedReferenceSchemaContract updated =
				schema.withIndexed(null);

			assertTrue(updated.isIndexedInherited());
		}

		@Test
		@DisplayName("should set faceted inherited when null")
		void shouldSetFacetedInheritedWhenNull() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				new Scope[]{Scope.LIVE},
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertFalse(schema.isFacetedInherited());

			final ReflectedReferenceSchemaContract updated =
				schema.withFaceted(null);

			assertTrue(updated.isFacetedInherited());
		}
	}

	@Nested
	@DisplayName("Equals and hashCode")
	class EqualsAndHashCode {

		@Test
		@DisplayName("should be equal for same parameters")
		void shouldBeEqualForSameParameters() {
			final ReflectedReferenceSchema a = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			final ReflectedReferenceSchema b = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertEquals(a, b);
			assertEquals(a.hashCode(), b.hashCode());
		}

		@Test
		@DisplayName("should not be equal when reflected reference name differs")
		void shouldNotBeEqualWhenReflectedReferenceNameDiffers() {
			final ReflectedReferenceSchema a = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			final ReflectedReferenceSchema b = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "otherRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertNotEquals(a, b);
		}

		@Test
		@DisplayName("should not be equal when inheritance flags differ")
		void shouldNotBeEqualWhenInheritanceFlagsDiffer() {
			// schema with inherited description (null)
			final ReflectedReferenceSchema inherited = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null,
				null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// schema with explicit description
			final ReflectedReferenceSchema explicit = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"Explicit description",
				null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertNotEquals(inherited, explicit);
		}

		@Test
		@DisplayName("should not be equal when attribute inheritance behavior differs")
		void shouldNotBeEqualWhenAttributeInheritanceBehaviorDiffers() {
			final ReflectedReferenceSchema a = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"desc", null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);
			final ReflectedReferenceSchema b = ReflectedReferenceSchema._internalBuild(
				"reflected",
				"desc", null,
				"Brand",
				"brandRef",
				Cardinality.ZERO_OR_ONE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertNotEquals(a, b);
		}

		@Test
		@DisplayName("should equal its unbound copy once bound to the original reference")
		void shouldEqualUnboundCopyWhenBound() {
			final ReflectedReferenceSchema unbound = createFullyInheritingReflectedReference(Map.of());
			final ReflectedReferenceSchema bound = unbound.withReferencedSchema(createOriginalReference());
			final ReflectedReferenceSchema boundWithAttributes = unbound.withReferencedSchema(
				createOriginalReferenceWithAttributes(Map.of("a", createAttribute("a", String.class)))
			);

			assertEquals(unbound, bound);
			assertEquals(bound, unbound);
			assertEquals(unbound.hashCode(), bound.hashCode());
			assertEquals(unbound, boundWithAttributes);
			assertEquals(unbound.hashCode(), boundWithAttributes.hashCode());
		}

		@Test
		@DisplayName("should equal a copy whose inherited value was overridden and inherited again")
		void shouldEqualCopyWhoseInheritedValueWasRestored() {
			final ReflectedReferenceSchema bound = createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(createOriginalReference());
			final ReflectedReferenceSchema restored = (ReflectedReferenceSchema) (
				(ReflectedReferenceSchema) bound.withDescription("overridden")
			).withDescription(null);

			assertEquals(bound, restored);
			assertEquals(bound.hashCode(), restored.hashCode());
		}

		@Test
		@DisplayName("should not equal a copy declaring explicitly the value it would inherit")
		void shouldNotEqualCopyDeclaringInheritedValueExplicitly() {
			final ReferenceSchema original = createOriginalReference();
			final ReflectedReferenceSchema inheriting = createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(original);
			final ReflectedReferenceSchema explicit = (ReflectedReferenceSchema) inheriting.withDescription(
				original.getDescription()
			);

			assertEquals(original.getDescription(), explicit.getDescription());
			assertNotEquals(inheriting, explicit);
		}

		@Test
		@DisplayName("should not equal a copy that inherits the attribute the other declares")
		void shouldNotEqualCopyInheritingAttributeTheOtherDeclares() {
			final AttributeSchema attribute = createAttribute("a", String.class);
			final ReflectedReferenceSchema declaring = createFullyInheritingReflectedReference(Map.of("a", attribute))
				.withReferencedSchema(createOriginalReferenceWithAttributes(Map.of()));
			final ReflectedReferenceSchema inheriting = createFullyInheritingReflectedReference(Map.of())
				.withReferencedSchema(createOriginalReferenceWithAttributes(Map.of("a", attribute)));

			assertEquals(declaring.getAttributes(), inheriting.getAttributes());
			assertNotEquals(declaring, inheriting);
		}

		@Test
		@DisplayName("should classify every field as part of the own definition or as derived")
		void shouldClassifyEveryField() {
			final Set<String> ownDefinition = Set.of(
				"name", "nameVariants", "referencedEntityType", "reflectedReferenceName", "referencedEntityTypeManaged",
				"conflictResolutionOverride", "descriptionInherited", "description", "deprecatedInherited",
				"deprecationNotice", "cardinalityInherited", "cardinality", "indexedInherited", "indexedInScopes",
				"indexedComponentsInherited", "indexedComponentsInScopes", "facetedInherited", "facetedInScopes",
				"facetedPartiallyInScopes", "bucketedInScopes", "bucketedPartiallyInScopes",
				"attributesInheritanceBehavior", "attributeInheritanceFilter", "attributes",
				"sortableAttributeCompounds",
				"searchableThroughInScopes", "searchableThroughWeight"
			);
			final Set<String> derived = Set.of(
				// the bound original and what is taken over from it
				"reflectedReference", "inheritedAttributes", "referencedGroupType", "groupTypeNameVariants",
				"referencedGroupTypeManaged", "entityTypeNameVariants",
				// indexes derived from the compared properties
				"indexedScopes", "histogramNameVariantIndexInScopes", "representativeAttributeDefinition",
				"sortableAttributeCompoundNameIndex", "attributeNameIndex", "nonNullableOrDefaultValueAttributes",
				"attributeToSortableAttributeCompoundIndex"
			);
			final Set<String> declaredFields = new TreeSet<>();
			for (Class<?> type = ReflectedReferenceSchema.class; type != Object.class; type = type.getSuperclass()) {
				for (Field field : type.getDeclaredFields()) {
					if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
						declaredFields.add(field.getName());
					}
				}
			}
			final Set<String> classified = new TreeSet<>(ownDefinition);
			classified.addAll(derived);
			assertEquals(
				classified, declaredFields,
				"Every field of a reflected reference must be compared by equals as part of its own definition, " +
					"or classified as derived from the original or from the compared properties."
			);
		}
	}

	/** Composition belongs to the reflected reference's own definition, even before binding its original. */
	@Test
	@DisplayName("should compare the reflected reference's composition mode and ranking weight")
	@Tag(FULLTEXT)
	void shouldCompareCompositionDefinition() {
		final ReflectedReferenceSchema baseline = ReflectedReferenceSchema._internalBuild(
			"reflected", "Product", "productRef", null, DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
		final ReflectedReferenceSchema same = ReflectedReferenceSchema._internalBuild(
			"reflected", "Product", "productRef", null, DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
		assertEquals(baseline, same);
		assertEquals(baseline.hashCode(), same.hashCode());
		assertNotEquals(baseline, ReflectedReferenceSchema._internalBuild(
			"reflected", "Product", "productRef",
			Map.of(Scope.LIVE, io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION),
			DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		));
		assertNotEquals(baseline, ReflectedReferenceSchema._internalBuild(
			"reflected", "Product", "productRef", null, valueOf(0.75)
		));
	}

	/**
	 * Creates an unbound reflected reference to `Product.productRef` that inherits every property and every attribute
	 * of the original reference and declares the given attributes itself.
	 *
	 * @param declaredAttributes the attributes declared on the reflected reference
	 * @return the unbound reflected reference
	 */
	@Nonnull
	private static ReflectedReferenceSchema createFullyInheritingReflectedReference(
		@Nonnull Map<String, AttributeSchemaContract> declaredAttributes
	) {
		return ReflectedReferenceSchema._internalBuild(
			"reflected",
			null, null,
			"Product",
			"productRef",
			null,
			null,
			null,
			null,
			null, null, null,
			declaredAttributes,
			Collections.emptyMap(),
			AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT,
			null,
			null, DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	@Nested
	@DisplayName("Conflict resolution override")
	class ConflictResolutionOverrideGuard {

		/**
		 * Builds a fresh {@link InternalEntitySchemaBuilder} for a "Product" entity in an empty test catalog,
		 * suitable for declaring a reflected reference whose builder can then be exercised.
		 *
		 * @return a new entity schema builder
		 */
		@Nonnull
		private static InternalEntitySchemaBuilder createProductSchemaBuilder() {
			return new InternalEntitySchemaBuilder(
				CatalogSchema._internalBuild(
					"testCatalog",
					NamingConvention.generate("testCatalog"),
					null,
					EnumSet.allOf(CatalogEvolutionMode.class),
					EmptyEntitySchemaAccessor.INSTANCE
				),
				EntitySchema._internalBuild("Product")
			);
		}

		@Test
		@DisplayName("should reject a conflict resolution override on a reflected reference")
		void shouldRejectConflictResolutionOverrideOnReflectedReference() {
			final InternalEntitySchemaBuilder entitySchemaBuilder = createProductSchemaBuilder();

			// the reflected-reference builder always inherits the override from its target reference, so any
			// attempt to set one explicitly must fail fast rather than silently establish an unsupported state
			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> entitySchemaBuilder.withReflectedReferenceToEntity(
					"marketingBrand",
					"Brand",
					"productsInBrand",
					whichIs -> whichIs.withConflictResolutionOverride(ConflictResolutionOverride.GRANULAR)
				)
			);

			final String message = ex.getMessage();
			assertTrue(
				message.contains("reflected reference"),
				"Expected message to mention reflected reference, got: " + message
			);
			assertTrue(
				message.contains("inherited"),
				"Expected message to mention inheritance from the target reference, got: " + message
			);
		}
	}

	@Nested
	@DisplayName("WithUpdatedReferencedGroupType")
	class WithUpdatedReferencedGroupTypeTests {

		@Test
		@DisplayName("should throw on withUpdatedReferencedGroupType")
		void shouldThrowOnUpdatedReferencedGroupType() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			assertThrows(
				GenericEvitaInternalError.class,
				() -> schema.withUpdatedReferencedGroupType("SomeGroup")
			);
		}
	}

	@Nested
	@DisplayName("Inherited attributes tracking")
	class InheritedAttributesTracking {

		@Test
		@DisplayName("should report empty inherited attributes when no reflected reference")
		void shouldReportEmptyInheritedAttributesWhenNoReflectedRef() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected", "Brand", "brandRef",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Set<String> inherited = schema.getInheritedAttributes();
			assertTrue(inherited.isEmpty());
		}

		@Test
		@DisplayName("should track inherited attribute names after binding")
		void shouldTrackInheritedAttributeNamesAfterBinding() {
			final AttributeSchema attrA = createAttribute("attrA", String.class);
			final AttributeSchema attrB = createAttribute("attrB", Integer.class);

			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				null, null,
				"Product",
				"productRef",
				Cardinality.ZERO_OR_ONE,
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				new String[]{"attrA"},
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithAttributes(
				Map.of("attrA", attrA, "attrB", attrB)
			);
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			final Set<String> inherited = bound.getInheritedAttributes();
			assertEquals(1, inherited.size());
			assertTrue(inherited.contains("attrA"));
			assertFalse(inherited.contains("attrB"));
		}
	}

	@Nested
	@DisplayName("Validation")
	class Validation {

		/**
		 * Builds an {@link EntitySchema} for "Product" that contains a reference "productRef"
		 * targeting the given entity type, along with the matching catalog schema.
		 *
		 * @param ownerEntityType the entity type that the "productRef" reference targets
		 * @param originalReference the original reference schema to include in Product
		 * @return array of [CatalogSchema, ownerEntitySchema]
		 */
		private static Object[] buildCatalogAndSchemas(
			@Nonnull String ownerEntityType,
			@Nonnull ReferenceSchemaContract originalReference
		) {
			final EntitySchema ownerSchema = EntitySchema._internalBuild(ownerEntityType);
			final EntitySchema productSchema = EntitySchema._internalBuild(
				1, "Product",
				NamingConvention.generate("Product"),
				null, null,
				null,
				true, false, null, false, (Set<Scope>) null, 2,
				Collections.emptySet(), Collections.emptySet(),
				Collections.emptyMap(), Collections.emptyMap(),
				Map.of("productRef", originalReference),
				EnumSet.allOf(EvolutionMode.class),
				Collections.emptyMap()
			);
			final CatalogSchema catalogSchema = CatalogSchema._internalBuild(
				"testCatalog",
				NamingConvention.generate("testCatalog"),
				null,
				EnumSet.allOf(CatalogEvolutionMode.class),
				new EntitySchemaProvider() {
					@Nonnull
					@Override
					public Collection<EntitySchemaContract> getEntitySchemas() {
						return List.of(ownerSchema, productSchema);
					}

					@Nonnull
					@Override
					public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
						if ("Product".equals(entityType)) {
							return Optional.of(productSchema);
						}
						if (ownerEntityType.equals(entityType)) {
							return Optional.of(ownerSchema);
						}
						return Optional.empty();
					}
				}
			);
			return new Object[]{catalogSchema, ownerSchema};
		}

		/**
		 * Verifies that validate() reports an error when facetedPartially is configured
		 * for a scope that is not faceted.
		 */
		@Test
		@DisplayName("should fail when facetedPartially set for non-faceted scope")
		void shouldFailValidationWhenFacetedPartiallySetForNonFacetedScope() {
			final Expression expression = ExpressionFactory.parse("1 > 0");
			// Original reference from Product -> Category
			final ReferenceSchema originalReference = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null, Cardinality.ZERO_OR_MORE,
				"Category",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				EnumSet.of(Scope.LIVE),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Build reflected reference with facetedPartially in LIVE but NOT faceted
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				Collections.emptyMap(),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				Cardinality.ZERO_OR_MORE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE, // NOT faceted in any scope
				new ScopedFacetedPartially[]{
					new ScopedFacetedPartially(Scope.LIVE, expression) // but facetedPartially set
				},
				Collections.emptyMap(),
				Collections.emptyMap(),
				false, false, false, false, false,
				false, // facetedInherited = false
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				originalReference,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Object[] schemas = buildCatalogAndSchemas("Category", originalReference);
			final CatalogSchema catalogSchema = (CatalogSchema) schemas[0];
			final EntitySchema ownerSchema = (EntitySchema) schemas[1];

			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.validate(catalogSchema, ownerSchema)
			);
			assertTrue(
				ex.getMessage().contains("FacetedPartially expression is defined for scope"),
				"Expected error about facetedPartially for non-faceted scope, got: " + ex.getMessage()
			);
		}

		/**
		 * Verifies that validate() reports an error when faceted is inherited
		 * but facetedPartially expressions differ from the original reference.
		 */
		@Test
		@DisplayName("should fail when facetedPartially differs from inherited")
		void shouldFailValidationWhenFacetedPartiallyDiffersFromInherited() {
			final Expression originalExpr = ExpressionFactory.parse("1 > 0");
			final Expression differentExpr = ExpressionFactory.parse("2 > 1");

			// Original reference with facetedPartially in LIVE
			final ReferenceSchema originalReference = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null, Cardinality.ZERO_OR_MORE,
				"Category",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				EnumSet.of(Scope.LIVE),
				Map.of(Scope.LIVE, originalExpr),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Build reflected reference with facetedInherited=true but different facetedPartially
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				Collections.emptyMap(),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				Cardinality.ZERO_OR_MORE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				new Scope[]{Scope.LIVE}, // faceted in LIVE (but will be "inherited")
				new ScopedFacetedPartially[]{
					new ScopedFacetedPartially(Scope.LIVE, differentExpr) // different from original
				},
				Collections.emptyMap(),
				Collections.emptyMap(),
				false, false, false, false, false,
				true, // facetedInherited = true
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				originalReference,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Object[] schemas = buildCatalogAndSchemas("Category", originalReference);
			final CatalogSchema catalogSchema = (CatalogSchema) schemas[0];
			final EntitySchema ownerSchema = (EntitySchema) schemas[1];

			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.validate(catalogSchema, ownerSchema)
			);
			assertTrue(
				ex.getMessage().contains("FacetedPartially expressions differ from the original reference"),
				"Expected error about differing facetedPartially, got: " + ex.getMessage()
			);
		}

		/**
		 * Verifies that validate() reports an error when faceted is inherited
		 * but facetedInScopes differs from the original reference.
		 */
		@Test
		@DisplayName("should fail when facetedInScopes differs from inherited")
		void shouldFailValidationWhenFacetedInScopesDifferFromInherited() {
			// Original reference faceted in LIVE only
			final ReferenceSchema originalReference = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null, Cardinality.ZERO_OR_MORE,
				"Category",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				EnumSet.of(Scope.LIVE),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Build reflected reference with facetedInherited=true but NO faceted scopes (differs from original)
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				Collections.emptyMap(),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				Cardinality.ZERO_OR_MORE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				null,
				Scope.NO_SCOPE, // empty — differs from original's LIVE
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				false, false, false, false, false,
				true, // facetedInherited = true
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				originalReference,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Object[] schemas = buildCatalogAndSchemas("Category", originalReference);
			final CatalogSchema catalogSchema = (CatalogSchema) schemas[0];
			final EntitySchema ownerSchema = (EntitySchema) schemas[1];

			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.validate(catalogSchema, ownerSchema)
			);
			assertTrue(
				ex.getMessage().contains("Faceted scopes differ from the original reference"),
				"Expected error about differing faceted scopes, got: " + ex.getMessage()
			);
		}

		/**
		 * Verifies that validate() reports an error when indexed is inherited
		 * but indexedInScopes differs from the original reference.
		 */
		@Test
		@DisplayName("should fail when indexedInScopes differs from inherited")
		void shouldFailValidationWhenIndexedInScopesDifferFromInherited() {
			// Original reference indexed in LIVE with FOR_FILTERING
			final ReferenceSchema originalReference = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null, Cardinality.ZERO_OR_MORE,
				"Category",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				Collections.emptySet(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Build reflected reference with indexedInherited=true but different indexed scopes
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				Collections.emptyMap(),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				Cardinality.ZERO_OR_MORE,
				// indexed in LIVE with FOR_SORTING — differs from original's FOR_FILTERING
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)
				},
				null,
				Scope.NO_SCOPE,
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				false, false, false,
				true, // indexedInherited = true
				false,
				false,
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				originalReference,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Object[] schemas = buildCatalogAndSchemas("Category", originalReference);
			final CatalogSchema catalogSchema = (CatalogSchema) schemas[0];
			final EntitySchema ownerSchema = (EntitySchema) schemas[1];

			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.validate(catalogSchema, ownerSchema)
			);
			assertTrue(
				ex.getMessage().contains("Indexed scopes differ from the original reference"),
				"Expected error about differing indexed scopes, got: " + ex.getMessage()
			);
		}

		/**
		 * Verifies that validate() reports an error when indexed components are inherited
		 * but indexedComponentsInScopes differs from the original reference.
		 */
		@Test
		@DisplayName("should fail when indexedComponentsInScopes differs from inherited")
		void shouldFailValidationWhenIndexedComponentsDifferFromInherited() {
			// Original reference with default indexed components for LIVE
			final ReferenceSchema originalReference = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null, Cardinality.ZERO_OR_MORE,
				"Category",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				),
				Collections.emptySet(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Build reflected reference with indexedComponentsInherited=true but different components
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				Collections.emptyMap(),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				Cardinality.ZERO_OR_MORE,
				new ScopedReferenceIndexType[]{
					new ScopedReferenceIndexType(Scope.LIVE, ReferenceIndexType.FOR_FILTERING)
				},
				// explicitly set different components than original
				new ScopedReferenceIndexedComponents[]{
					new ScopedReferenceIndexedComponents(
						Scope.LIVE,
						new ReferenceIndexedComponents[]{ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY}
					)
				},
				Scope.NO_SCOPE,
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				false, false, false, false,
				true, // indexedComponentsInherited = true
				false,
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				originalReference,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final Object[] schemas = buildCatalogAndSchemas("Category", originalReference);
			final CatalogSchema catalogSchema = (CatalogSchema) schemas[0];
			final EntitySchema ownerSchema = (EntitySchema) schemas[1];

			final InvalidSchemaMutationException ex = assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.validate(catalogSchema, ownerSchema)
			);
			assertTrue(
				ex.getMessage().contains("Indexed components differ from the original reference"),
				"Expected error about differing indexed components, got: " + ex.getMessage()
			);
		}
	}

	@Nested
	@DisplayName("Bucketed inheritance")
	class BucketedInheritance {

		/**
		 * Verifies that a {@link ReflectedReferenceSchema} with null bucketed fields does NOT
		 * inherit bucketed settings from the original reference — bucketed must be explicit.
		 */
		@Test
		@DisplayName("should not inherit bucketed from original reference")
		void shouldNotInheritBucketedFromOriginalReference() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				NamingConvention.generate("Product"),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				null,
				null,
				null,
				null,
				null,
				null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				true, true, true,
				true, true,
				true,
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithBucketed();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			// bucketed is always explicit — null means empty, not inherited
			assertFalse(bound.isBucketedInScope(Scope.LIVE));
			assertFalse(bound.isBucketedInScope(Scope.ARCHIVED));
			assertTrue(bound.getAllHistogramIndexDefinitions().isEmpty());
			assertNull(bound.getBucketedPartiallyInScope(Scope.LIVE));
		}

		/**
		 * Verifies that a {@link ReflectedReferenceSchema} with explicit bucketed settings retains them
		 * even when bound to an original with different bucketed settings.
		 */
		@Test
		@DisplayName("should keep explicit bucketed when not inherited")
		void shouldKeepExplicitBucketedWhenNotInherited() {
			final ReflectedReferenceSchema schema = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				NamingConvention.generate("Product"),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				null,
				null,
				null,
				null,
				null,
				new ScopedHistogramIndexDefinition[]{
					new ScopedHistogramIndexDefinition(Scope.LIVE, "myOwnHist", null, null)
				},
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				true, true, true,
				true, true,
				true,
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			final ReferenceSchema original = createOriginalReferenceWithBucketed();
			final ReflectedReferenceSchema bound = schema.withReferencedSchema(original);

			// should retain explicit bucketed definition, not the original's
			assertTrue(bound.isBucketedInScope(Scope.LIVE));
			assertEquals(
				"myOwnHist",
				bound.getHistogramIndexDefinition(Scope.LIVE, "myOwnHist").nameOfTheIndex()
			);
			assertNull(bound.getHistogramIndexDefinition(Scope.LIVE, "myOwnHist").valueExpression());
		}

		/**
		 * Verifies that the first (simpler) constructor of {@link ReflectedReferenceSchema} does
		 * not inherit bucketed settings from the original reference — bucketed defaults to empty.
		 */
		@Test
		@DisplayName("should not inherit bucketed via first constructor")
		void shouldNotInheritBucketedViaFirstConstructor() {
			final ReferenceSchema original = createOriginalReferenceWithBucketed();

			final ReflectedReferenceSchema schema = new ReflectedReferenceSchema(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null, null,
				"Product",
				"productRef",
				null, null, null,
				null, null, null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				original,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// bucketed is always explicit — null means empty, not inherited
			assertFalse(schema.isBucketedInScope(Scope.LIVE));
			assertTrue(schema.getAllHistogramIndexDefinitions().isEmpty());
			assertNull(schema.getBucketedPartiallyInScope(Scope.LIVE));
		}
	}

	@Nested
	@DisplayName("Bucketed-indexed consistency")
	class BucketedIndexedConsistency {

		/**
		 * Verifies that `withReferencedSchema()` throws when the resolved bucketed scopes
		 * are not a subset of the resolved indexed scopes. The reflected reference has explicit
		 * bucketed in LIVE but inherits indexed from the original, which only indexes ARCHIVED.
		 */
		@Test
		@DisplayName("should throw in withReferencedSchema when bucketed scope is not indexed")
		void shouldThrowInWithReferencedSchemaWhenBucketedScopeNotIndexed() {
			// Original reference: indexed in ARCHIVED only (not LIVE)
			final ReferenceSchema original = ReferenceSchema._internalBuild(
				"productRef",
				NamingConvention.generate("productRef"),
				null, null,
				Cardinality.ZERO_OR_MORE,
				"Product",
				Collections.emptyMap(),
				true,
				null,
				Collections.emptyMap(),
				false,
				Map.of(Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING),
				ReferenceSchema.defaultIndexedComponents(
					Map.of(Scope.ARCHIVED, ReferenceIndexType.FOR_FILTERING)
				),
				Collections.emptySet(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				Collections.emptyMap(),
				ConflictResolutionOverride.INHERITED,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// Reflected reference: inherited indexed, explicit bucketed in LIVE
			final ReflectedReferenceSchema reflected = ReflectedReferenceSchema._internalBuild(
				"reflected",
				NamingConvention.generate("reflected"),
				null, null,
				"Product",
				NamingConvention.generate("Product"),
				null,
				Collections.emptyMap(),
				false,
				"productRef",
				null,
				null,    // indexed inherited
				null,
				null,    // faceted inherited
				null,
				new ScopedHistogramIndexDefinition[]{
					new ScopedHistogramIndexDefinition(Scope.LIVE, "priceHist", null, null)
				},
				null,
				Collections.emptyMap(),
				Collections.emptyMap(),
				true, true, true,
				true, true,       // indexed inherited
				true,
				AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
				null,
				null,
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			);

			// withReferencedSchema resolves indexed from original (ARCHIVED only)
			// but bucketed stays as explicit LIVE — this is inconsistent and should throw
			assertThrows(
				InvalidSchemaMutationException.class,
				() -> reflected.withReferencedSchema(original),
				"Expected InvalidSchemaMutationException because bucketed LIVE scope is not indexed"
			);
		}

		/**
		 * Verifies that the Map-based `_internalBuild` overload (used by deserializers)
		 * validates bucketed-vs-indexed consistency, rejecting bucketed in a scope that is
		 * not indexed.
		 */
		@Test
		@DisplayName("should throw in _internalBuild Map overload when bucketed scope is not indexed")
		void shouldThrowInInternalBuildMapOverloadWhenBucketedScopeNotIndexed() {
			final EnumMap<Scope, Map<String, HistogramIndexDefinition>> bucketedMap = new EnumMap<>(Scope.class);
			bucketedMap.put(
				Scope.LIVE,
				Map.of("priceHist", HistogramIndexDefinition.of("priceHist", null))
			);

			assertThrows(
				InvalidSchemaMutationException.class,
				() -> ReflectedReferenceSchema._internalBuild(
					"reflected",
					NamingConvention.generate("reflected"),
					null, null,
					"Product",
					"productRef",
					Cardinality.ZERO_OR_ONE,
					// indexed in LIVE with NONE — effectively not indexed
					Map.of(Scope.LIVE, ReferenceIndexType.NONE),
					Collections.emptyMap(),
					EnumSet.noneOf(Scope.class),
					Collections.emptyMap(),
					bucketedMap,          // bucketed in LIVE
					Collections.emptyMap(),
					Collections.emptyMap(),
					Collections.emptyMap(),
					AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED,
					null,
					null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
				),
				"Expected InvalidSchemaMutationException because bucketed LIVE scope has index type NONE"
			);
		}
	}
}
