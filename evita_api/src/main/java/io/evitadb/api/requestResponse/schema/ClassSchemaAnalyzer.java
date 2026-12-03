/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SchemaPostProcessor;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaClassInvalidException;
import io.evitadb.api.requestResponse.data.annotation.*;
import io.evitadb.api.requestResponse.data.annotation.ReflectedReference.InheritableBoolean;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor.CatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor.ReferenceSchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaEditor.ReflectedReferenceSchemaBuilder;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStepParameter;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps;
import io.evitadb.api.requestResponse.schema.analysis.NormalizingAnalysisStep;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.utils.GenericsUtils;
import one.edee.oss.proxycian.utils.GenericsUtils.GenericBundle;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Analyzer is a stateful class, that traverses record / class getters or fields for annotations from `io.data.annotation`
 * package and sets up the entity / catalog schema accordingly.
 *
 * Schema reconciliation contract:
 *
 * - **Structural elements** (attributes, associated data, references, sortable compounds) are
 *   only created or expanded — the analyzer never removes them. Removal of a deprecated property
 *   must happen explicitly outside this analyzer.
 * - **Annotation flag reconciliation** is symmetric for booleans and their enum analogues
 *   (`nullable`, `localized`, `representative`, `filterable`, `sortable`, `unique`, `uniqueGlobally`,
 *   `faceted`, …). The class annotation is the source of truth: if a flag is `false` / `NOT_UNIQUE`
 *   on the annotation but `true` on the schema, the analyzer flips the schema back to match.
 *   This means a bare `@Attribute String foo()` is a strong assertion that every default-valued
 *   flag must be at its default — re-analyzing such a class clears any previously-set flag on
 *   the same attribute.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 * @see Entity
 * @see PrimaryKey
 * @see Attribute
 * @see AssociatedData
 * @see ParentEntity
 * @see Reference
 * @see PriceForSale
 */
@NotThreadSafe
public class ClassSchemaAnalyzer {
	/**
	 * Set of annotation types that reference other schema elements and must be processed
	 * after their corresponding defining annotations. These are annotations ending with
	 * "Ref" suffix that depend on the main schema definitions being already present.
	 */
	private static final Set<Class<? extends Annotation>> DEPENDENT_ANNOTATIONS = Set.of(
		ReferenceRef.class,
		AttributeRef.class,
		AssociatedDataRef.class,
		PrimaryKeyRef.class,
		PriceForSaleRef.class
	);
	/**
	 * The model class representing the Entity model.
	 */
	private final Class<?> modelClass;
	/**
	 * This function allows to resolve the subclass of the passed class for particular reference name. This is used to
	 * resolve the proper type of the subclass when the main class returns only a supertype.
	 */
	private final BiFunction<String, Class<?>, Class<?>> subClassResolver;
	/**
	 * Reflection lookup is used to speed up reflection operation by memoizing the results for examined classes.
	 */
	private final ReflectionLookup reflectionLookup;
	/**
	 * The consumer that should be called after schemas has been altered but just before the changes has been applied.
	 */
	private final SchemaPostProcessor postProcessor;
	/**
	 * Contains all attributes that were already defined within the model class.
	 */
	private final Map<String, String> attributesDefined = new HashMap<>(32);
	/**
	 * Contains all associated data that were already defined within the model class.
	 */
	private final Map<String, String> associatedDataDefined = new HashMap<>(32);
	/**
	 * Contains all references that were already defined within the model class.
	 */
	private final Map<String, String> referencesDefined = new HashMap<>(32);
	/**
	 * Temporary flag - true when annotation PrimaryKey is used in the entity class.
	 */
	private boolean primaryKeyDefined = false;
	/**
	 * Temporary flag - true when annotation PriceForSale is used in the entity class.
	 */
	private boolean sellingPriceDefined = false;

	/**
	 * Extracts the entity type from a given class using reflection.
	 *
	 * @param classToAnalyse   The class to be analyzed.
	 * @param reflectionLookup The reflection lookup utility.
	 * @return An Optional containing the entity type if found, or an empty Optional otherwise.
	 */
	@Nonnull
	public static Optional<String> extractEntityTypeFromClass(
		@Nonnull Class<?> classToAnalyse, @Nonnull ReflectionLookup reflectionLookup) {
		return Objects.requireNonNull(
			reflectionLookup.extractFromClass(
				classToAnalyse, EntityRef.class,
				clazz -> {
					final EntityRef entityRef = reflectionLookup.getClassAnnotation(clazz, EntityRef.class);
					if (entityRef != null) {
						return ofNullable(entityRef.value())
							.filter(it -> !it.isBlank())
							.or(() -> of(reflectionLookup.findOriginClass(clazz, entityRef).getSimpleName()));
					}
					final Entity entity = reflectionLookup.getClassAnnotation(clazz, Entity.class);
					if (entity != null) {
						return ofNullable(entity.name())
							.filter(it -> !it.isBlank())
							.or(() -> of(reflectionLookup.findOriginClass(clazz, entity).getSimpleName()));
					}
					return empty();
				}
			)
		);
	}

	/**
	 * Attempts to retrieve default value from a getter with default implementation.
	 */
	@Nullable
	public static Serializable extractDefaultValue(@Nonnull Class<?> definingClass, @Nonnull Method getter) {
		try {

			final Constructor<Lookup> constructor = Lookup.class.getDeclaredConstructor(Class.class);
			constructor.setAccessible(true);

			final Class<?> declaringClass = getter.getDeclaringClass();
			final MethodHandle methodHandle = constructor.newInstance(declaringClass).unreflectSpecial(
				getter, declaringClass);
			final Object proxy = Proxy.newProxyInstance(
				definingClass.getClassLoader(), new Class<?>[]{definingClass},
				(theProxy, method, args) -> {
					throw new UnsupportedOperationException();
				}
			);
			return (Serializable) methodHandle.bindTo(proxy).invokeWithArguments();

		} catch (Error e) {
			// never swallow JVM errors (OutOfMemoryError, StackOverflowError, etc.)
			throw e;
		} catch (Throwable ex) {
			return null;
		}
	}

	/**
	 * Method resolves the proper type from the method return type unwrapping the optional and collection types.
	 */
	@Nonnull
	static Class<?> extractReturnType(@Nonnull Class<?> modelClass, @Nonnull Method getter) {
		final Class<?> theType;
		if (Optional.class.isAssignableFrom(getter.getReturnType())) {
			final List<GenericBundle> genericTypes = GenericsUtils.getNestedMethodReturnTypes(modelClass, getter);
			final Class<?> secondType = genericTypes.size() > 1 ?
				genericTypes.get(1).getResolvedType() :
				genericTypes.get(0).getResolvedType();
			if (Collection.class.isAssignableFrom(secondType) && genericTypes.size() > 2) {
				theType = Array.newInstance(genericTypes.get(2).getResolvedType(), 0).getClass();
			} else {
				theType = secondType;
			}
		} else if (OptionalInt.class.isAssignableFrom(getter.getReturnType())) {
			theType = int.class;
		} else if (OptionalLong.class.isAssignableFrom(getter.getReturnType())) {
			theType = long.class;
		} else if (Collection.class.isAssignableFrom(getter.getReturnType())) {
			return Array.newInstance(
					GenericsUtils.getGenericTypeFromCollection(modelClass, getter.getGenericReturnType()), 0)
				.getClass();
		} else {
			theType = getter.getReturnType();
		}
		return theType;
	}

	/**
	 * Method resolves the proper type from the field return type unwrapping the optional and collection types.
	 */
	@Nonnull
	static Class<?> extractFieldType(@Nonnull Class<?> modelClass, @Nonnull Field field) {
		final Class<?> theType;
		if (Optional.class.isAssignableFrom(field.getType())) {
			final List<GenericBundle> genericTypes = GenericsUtils.getNestedFieldTypes(modelClass, field);
			final Class<?> secondType = genericTypes.size() > 1 ?
				genericTypes.get(1).getResolvedType() :
				genericTypes.get(0).getResolvedType();
			if (Collection.class.isAssignableFrom(secondType) && genericTypes.size() > 2) {
				theType = Array.newInstance(genericTypes.get(2).getResolvedType(), 0).getClass();
			} else {
				theType = secondType;
			}
		} else if (OptionalInt.class.isAssignableFrom(field.getType())) {
			theType = int.class;
		} else if (OptionalLong.class.isAssignableFrom(field.getType())) {
			theType = long.class;
		} else if (Collection.class.isAssignableFrom(field.getType())) {
			return Array.newInstance(GenericsUtils.getGenericTypeFromCollection(modelClass, field.getGenericType()), 0)
				.getClass();
		} else {
			theType = field.getType();
		}
		return theType;
	}

	/**
	 * Method resolves the proper type from the recordComponent return type unwrapping the optional and collection types.
	 */
	@Nonnull
	static Class<?> extractRecordComponentType(@Nonnull Class<?> modelClass, @Nonnull RecordComponent recordComponent) {
		final Class<?> theType;
		if (Optional.class.isAssignableFrom(recordComponent.getType())) {
			final List<GenericBundle> genericTypes = GenericsUtils.getNestedRecordComponentType(
				modelClass, recordComponent);
			final Class<?> secondType = genericTypes.size() > 1 ?
				genericTypes.get(1).getResolvedType() :
				genericTypes.get(0).getResolvedType();
			if (Collection.class.isAssignableFrom(secondType) && genericTypes.size() > 2) {
				theType = Array.newInstance(genericTypes.get(2).getResolvedType(), 0).getClass();
			} else {
				theType = secondType;
			}
		} else if (OptionalInt.class.isAssignableFrom(recordComponent.getType())) {
			theType = int.class;
		} else if (OptionalLong.class.isAssignableFrom(recordComponent.getType())) {
			theType = long.class;
		} else if (Collection.class.isAssignableFrom(recordComponent.getType())) {
			return Array.newInstance(
					GenericsUtils.getGenericTypeFromCollection(modelClass, recordComponent.getGenericType()), 0)
				.getClass();
		} else {
			theType = recordComponent.getType();
		}
		return theType;
	}

	/**
	 * Resolves the type of an annotated attribute, mapping enum attributes to strings.
	 *
	 * @param attributeName the name of the attribute being defined
	 * @param type the class representing the attribute type
	 * @param <T> the generic type of the attribute
	 * @return the verified attribute type
	 * @throws InvalidSchemaMutationException when the attribute type is unsupported
	 */
	@Nonnull
	private static <T> Class<T> verifyAttributeType(@Nonnull String attributeName, @Nonnull Class<T> type) {
		// user enums are always represented as String, which is naturally supported
		if (type.isEnum()) {
			//noinspection unchecked
			return (Class<T>) String.class;
		}
		if (!EvitaDataTypes.isSupportedAttributeType(type)) {
			throw new InvalidSchemaMutationException(
				"For attribute `" + attributeName + "`, `" + type.getSimpleName() +
					"` is not a supported attribute type!"
			);
		}
		return type;
	}

	/**
	 * Method defines that entity will have the attribute according to {@link Attribute} annotation. Method checks
	 * whether there are no duplicate definitions of the same attribute in single model class.
	 */
	private static void defineAttribute(
		@Nullable CatalogSchemaBuilder catalogBuilder,
		@Nonnull AttributeProviderSchemaEditor<?, ?, ?> attributeSchemaEditor,
		@Nonnull Attribute attributeAnnotation,
		@Nonnull String attributeName,
		@Nonnull String definer,
		@Nonnull Class<? extends Serializable> attributeType,
		@Nullable Serializable defaultValue,
		@Nonnull Map<String, String> attributesAlreadyDefined
	) {
		if (attributesAlreadyDefined.containsKey(attributeName)) {
			throw new InvalidSchemaMutationException(
				"Entity model already defines attribute `" + attributeName + "` in `" + attributesAlreadyDefined.get(
					attributeName) + "`!"
			);
		} else {
			attributesAlreadyDefined.put(attributeName, definer);
		}
		final Consumer<AttributeSchemaEditor<?>> attributeBuilder = editor -> {
			// default value - only set if different, compared as stored values: arrays by their items, ranges also
			// by the representation of their bounds, which `equals` of a range does not compare
			ofNullable(defaultValue)
				.map(it -> EvitaDataTypes.toTargetType(it, editor.getType()))
				.filter(targetValue -> EvitaDataTypes.storedValueDiffers(editor.getDefaultValue(), targetValue))
				.ifPresent(editor::withDefaultValue);

			// description - only set if different
			if (!attributeAnnotation.description().isBlank() &&
				isStringNotEqual(editor.getDescription(), attributeAnnotation.description())) {
				editor.withDescription(attributeAnnotation.description());
			}
			// deprecation - only set if different
			if (!attributeAnnotation.deprecated().isBlank() &&
				isStringNotEqual(editor.getDeprecationNotice(), attributeAnnotation.deprecated())) {
				editor.deprecated(attributeAnnotation.deprecated());
			}
			// nullable - reconcile with annotation
			if (attributeAnnotation.nullable() && !editor.isNullable()) {
				editor.nullable();
			} else if (!attributeAnnotation.nullable() && editor.isNullable()) {
				editor.nonNullable();
			}

			applyAttributeScopedProperties(editor, attributeAnnotation);
			final NormalizingAnalysisStep[] normalization = Arrays.stream(attributeAnnotation.normalized())
				.map(definition -> AnalysisSteps.normalizingStep(
					definition.step(),
					Arrays.stream(definition.parameters())
						.map(parameter -> AnalysisSteps.parameter(parameter.name(), parameter.value()))
						.toArray(AnalysisStepParameter[]::new)
				))
				.toArray(NormalizingAnalysisStep[]::new);
			if (!editor.getNormalization().equals(Arrays.asList(normalization))) {
				editor.normalized(normalization);
			}
			// fulltext field settings - reconcile with annotation
			if (!attributeAnnotation.analyzer().equals(editor.getAnalyzer())) {
				editor.analyzer(attributeAnnotation.analyzer());
			}
			if (attributeAnnotation.lengthPivot() != editor.getLengthPivot()) {
				editor.lengthPivot(attributeAnnotation.lengthPivot());
			}
			final BigDecimal searchWeight = readAnnotationWeight(
				attributeAnnotation.searchWeight(), "Attribute `" + editor.getName() + "`"
			);
			if (searchWeight.compareTo(editor.getSearchWeight()) != 0) {
				editor.searchWeight(searchWeight);
			}

			// representative - reconcile with annotation
			if (attributeAnnotation.representative() && !editor.isRepresentative()) {
				editor.representative();
			} else if (!attributeAnnotation.representative() && editor.isRepresentative()) {
				editor.representative(() -> false);
			}
			// localized - reconcile with annotation
			if (attributeAnnotation.localized() && !editor.isLocalized()) {
				editor.localized();
			} else if (!attributeAnnotation.localized() && editor.isLocalized()) {
				editor.nonLocalized();
			}
			// indexed decimal places - applies to BigDecimal and BigDecimalNumberRange (incl. array variants),
			// whose values are scaled to comparable longs using this decimal-places count for filtering/sorting
			final Class<?> indexedBaseType = attributeType.isArray() ? attributeType.getComponentType() : attributeType;
			if ((BigDecimal.class.equals(indexedBaseType) || BigDecimalNumberRange.class.equals(indexedBaseType)) &&
				editor.getIndexedDecimalPlaces() != attributeAnnotation.indexedDecimalPlaces()) {
				editor.indexDecimalPlaces(attributeAnnotation.indexedDecimalPlaces());
			}
			// conflict resolution granularity override - reconcile with annotation (covers entity, global and
			// reference attributes, which all route through this consumer). A defaulted (INHERITED) annotation
			// carries no opinion and must never overwrite an explicit override set through the fluent builder,
			// otherwise an idempotent re-derivation would silently reset it back to INHERITED.
			if (attributeAnnotation.conflictResolution() != ConflictResolutionOverride.INHERITED &&
				attributeAnnotation.conflictResolution() != editor.getConflictResolutionOverride()) {
				editor.withConflictResolutionOverride(attributeAnnotation.conflictResolution());
			}
		};

		// An attribute is promoted to a (catalog-level) global attribute only when global uniqueness is requested -
		// either via `global=true`, the default-scope `uniqueGlobally`, or a per-scope `uniqueGlobally`. A per-scope
		// plain `unique` (within-collection) is an entity-level property and must NOT make the attribute global,
		// otherwise its uniqueness mutation is emitted at the catalog level and silently no-ops on the entity attribute.
		if (attributeAnnotation.global() ||
			attributeAnnotation.uniqueGlobally() != GlobalAttributeUniquenessType.NOT_UNIQUE ||
			Arrays.stream(attributeAnnotation.scope()).anyMatch(
				it -> it.uniqueGlobally() != GlobalAttributeUniquenessType.NOT_UNIQUE)
		) {
			Assert.notNull(
				catalogBuilder,
				"Cannot configure global attribute on reference!"
			);
			catalogBuilder.withAttribute(
				attributeName, attributeType,
				whichIs -> {
					attributeBuilder.accept(whichIs);

					if (attributeAnnotation.representative() && !whichIs.isRepresentative()) {
						whichIs.representative();
					} else if (!attributeAnnotation.representative() && whichIs.isRepresentative()) {
						whichIs.representative(() -> false);
					}

					applyGlobalAttributeScopedProperties(whichIs, attributeAnnotation);
				}
			);
			if (attributeSchemaEditor instanceof EntitySchemaBuilder entitySchemaBuilder) {
				final Boolean globalAttributeAlreadyDefined = entitySchemaBuilder.getAttribute(attributeName)
					.map(GlobalAttributeSchemaContract.class::isInstance)
					.orElse(false);
				if (!globalAttributeAlreadyDefined) {
					entitySchemaBuilder.withGlobalAttribute(attributeName);
				}
			}
		} else {
			if (attributeSchemaEditor instanceof EntitySchemaBuilder entitySchemaBuilder) {
				Assert.isPremiseValid(
					catalogBuilder != null,
					"Expected CatalogSchemaBuilder instance!"
				);
				final Optional<GlobalAttributeSchemaContract> catalogAttribute = catalogBuilder.getAttribute(
					attributeName);
				if (catalogAttribute.isPresent()) {
					final GlobalAttributeSchemaContract theAttribute = catalogAttribute.get();
					Assert.isTrue(
						theAttribute.getType().equals(attributeType),
						"The attribute `" + attributeName + "` has definition in catalog schema, which needs to be shared, " +
							"but the defined types doesn't match - required `" + theAttribute.getType() + "`, but found `" + attributeType + "`!"
					);
					entitySchemaBuilder.withGlobalAttribute(attributeName);
					return;
				}
			}

			attributeSchemaEditor.withAttribute(
				attributeName,
				EvitaDataTypes.toWrappedForm(attributeType),
				attributeBuilder::accept
			);
		}
	}

	/**
	 * Method determines the cardinality from {@link Reference#allowEmpty()} / {@link ReflectedReference#allowEmpty()}
	 * and the return type of the method - if it returns array type the multiple cardinality is returned.
	 *
	 * @param referenceType   type of the reference
	 * @param allowEmpty      value of {@link Reference#allowEmpty()} / {@link ReflectedReference#allowEmpty()}
	 * @param allowDuplicates value of {@link Reference#allowDuplicates()}
	 * @return resolved cardinality
	 */
	@Nonnull
	private static Cardinality getCardinality(
		@Nonnull Class<?> referenceType,
		boolean allowEmpty,
		boolean allowDuplicates
	) {
		final Cardinality cardinality;
		if (referenceType.isArray()) {
			cardinality = allowEmpty ?
				(allowDuplicates ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE) :
				(allowDuplicates ? Cardinality.ONE_OR_MORE_WITH_DUPLICATES : Cardinality.ONE_OR_MORE);
		} else {
			Assert.isTrue(
				!allowDuplicates,
				"Cannot set `allowDuplicates` to `true` when reference is not a collection or array!"
			);
			cardinality = allowEmpty ? Cardinality.ZERO_OR_ONE : Cardinality.EXACTLY_ONE;
		}
		return cardinality;
	}

	/**
	 * Attempts to retrieve default value from a field by invoking default constructor and get the value.
	 */
	@Nullable
	private static Serializable extractValueFromField(@Nonnull Class<?> definingClass, @Nonnull Field field) {
		try {
			final Constructor<?> defaultConstructor = definingClass.getConstructor();
			final Object blankInstance = defaultConstructor.newInstance();
			field.setAccessible(true);
			return (Serializable) field.get(blankInstance);
		} catch (Exception ex) {
			return null;
		}
	}

	/**
	 * Returns passed `name` if it's not blank otherwise asks `defaultNameSupplier` for it.
	 */
	@Nonnull
	private static String getNameOrElse(@Nonnull String name, @Nonnull Supplier<String> defaultNameSupplier) {
		return name.isBlank() ? defaultNameSupplier.get() : name.trim();
	}

	/**
	 * Compares two string values treating null and blank as equivalent.
	 *
	 * @param existing the existing value from schema
	 * @param newValue the new value from annotation
	 * @return true if values are effectively equal
	 */
	private static boolean isStringNotEqual(@Nullable String existing, @Nullable String newValue) {
		final String normalizedExisting = existing == null || existing.isBlank() ? null : existing;
		final String normalizedNew = newValue == null || newValue.isBlank() ? null : newValue;
		return !Objects.equals(normalizedExisting, normalizedNew);
	}

	/**
	 * Method defines that entity represents hierarchical structure according to {@link ParentEntity} annotation.
	 */
	private static void defineHierarchy(@Nonnull EntitySchemaBuilder entityBuilder) {
		if (!entityBuilder.isWithHierarchy()) {
			entityBuilder.withHierarchy();
		}
	}

	/**
	 * Applies the requested reference index type to the editor if it differs from the current type.
	 *
	 * @param editor    the reference schema editor
	 * @param requested the requested index type from annotation
	 * @param current   the current index type (may be null for inherited reflected references)
	 * @param scope     the scope to apply (null means default scope)
	 */
	private static void applyReferenceIndexType(
		@Nonnull ReferenceSchemaEditor<?> editor,
		@Nonnull ReferenceIndexType requested,
		@Nullable ReferenceIndexType current,
		@Nullable Scope scope
	) {
		if (requested == current) {
			return;
		}
		if (scope == null) {
			switch (requested) {
				case FOR_FILTERING -> editor.indexedForFiltering();
				case FOR_FILTERING_AND_PARTITIONING -> editor.indexedForFilteringAndPartitioning();
				case NONE -> editor.nonIndexed();
			}
		} else {
			switch (requested) {
				case FOR_FILTERING -> editor.indexedForFilteringInScope(scope);
				case FOR_FILTERING_AND_PARTITIONING -> editor.indexedForFilteringAndPartitioningInScope(scope);
				case NONE -> editor.nonIndexed(scope);
			}
		}
	}

	/**
	 * Applies the requested indexed components to the editor for the given scope when they differ
	 * from the current state.
	 *
	 * The call is a no-op when the scope is not indexed (`indexed == NONE`); components carry no
	 * meaning without an index, so a non-default annotation value silently drops in that case
	 * (matching `Reference#indexedComponents()` documentation).
	 *
	 * Idempotency: when the requested components match the current components on the editor,
	 * no mutation is fired. This keeps re-analysis (e.g. `@ReferenceRef` flow) from clobbering
	 * previously-set explicit components.
	 *
	 * @param editor    the reference schema editor
	 * @param requested the requested components from the annotation
	 * @param scope     the scope where components should be applied
	 */
	private static void applyReferenceIndexedComponents(
		@Nonnull ReferenceSchemaEditor<?> editor,
		@Nonnull ReferenceIndexedComponents[] requested,
		@Nonnull Scope scope
	) {
		if (editor.getReferenceIndexType(scope) == ReferenceIndexType.NONE) {
			return;
		}
		final Set<ReferenceIndexedComponents> requestedSet = requested.length == 0
			? Collections.emptySet()
			: EnumSet.copyOf(Arrays.asList(requested));
		final Set<ReferenceIndexedComponents> currentSet = editor.getIndexedComponents(scope);
		if (!requestedSet.equals(currentSet)) {
			editor.indexedWithComponentsInScope(scope, requested);
		}
	}

	/**
	 * Configures scope-aware properties (`indexed`, `indexedComponents`, `faceted`, `facetedPartially`,
	 * `bucketed`, `bucketedPartially`) on a {@link Reference}-driven editor.
	 *
	 * Behavior contract — see {@link Reference#scope()}:
	 *
	 * - When `reference.scope()` is empty, the general settings are applied to {@link Scope#DEFAULT_SCOPE}.
	 * - When `reference.scope()` is non-empty, the per-scope settings completely replace what the
	 *   general settings would otherwise produce. Asserts ensure the general scope-aware properties
	 *   were left at their (neutral) defaults so they aren't silently dropped.
	 *
	 * Note on `indexedComponents` asymmetry: there is no Assert that the general
	 * `reference.indexedComponents()` was left at its default in the per-scope branch.
	 * {@link Reference#indexedComponents()} defaults to `{REFERENCED_ENTITY}` (a positive default
	 * reflecting the common case). Asserting against that default would force every `scope = {…}`
	 * user to write a redundant override. The general value is therefore silently dropped when scope
	 * settings are present — same posture as {@link ReflectedReference#indexed()} (see method
	 * javadoc on {@link #applyReflectedReferenceScopedProperties}). Documented on
	 * {@link Reference#scope()}.
	 */
	private static void applyReferenceScopedProperties(
		@Nonnull ReferenceSchemaBuilder editor,
		@Nonnull Reference reference
	) {
		final ScopeReferenceSettings[] scopedDefinition = reference.scope();
		final Map<Scope, ReferenceSearchMode> searchableThrough = collectSearchableThroughModes(
			editor.getName(), reference.searchableThrough(), scopedDefinition
		);
		withdrawSearchableThroughModes(editor, searchableThrough);
		final Histogram[] bucketedProperty = reference.bucketed();
		if (ArrayUtils.isEmptyOrItsValuesNull(scopedDefinition)) {
			// general settings apply to DEFAULT_SCOPE
			applyReferenceIndexType(
				editor,
				reference.indexed(),
				editor.getReferenceIndexType(Scope.DEFAULT_SCOPE),
				null
			);
			applyReferenceIndexedComponents(editor, reference.indexedComponents(), Scope.DEFAULT_SCOPE);
			// faceted - reconcile DEFAULT_SCOPE with annotation; `facetedPartially` makes the reference faceted
			// even without `faceted = true`, so it must not drop the faceting the expression below re-adds
			final String facetedPartiallyExpr = reference.facetedPartially().value();
			if (reference.faceted() && !editor.isFacetedInScope(Scope.DEFAULT_SCOPE)) {
				editor.faceted();
			} else if (
				!reference.faceted() && facetedPartiallyExpr.isEmpty() && editor.isFacetedInScope(Scope.DEFAULT_SCOPE)
			) {
				editor.nonFaceted(Scope.DEFAULT_SCOPE);
			}
			applyPartialFaceting(editor, Scope.DEFAULT_SCOPE, facetedPartiallyExpr);
			applyBucketedHistograms(editor, Scope.DEFAULT_SCOPE, bucketedProperty);
			applyPartialBucketing(editor, Scope.DEFAULT_SCOPE, reference.bucketedPartially().value());
		} else {
			// per-scope settings COMPLETELY REPLACE general settings; assert general values stayed at defaults.
			Assert.isTrue(
				reference.indexed() == ReferenceIndexType.NONE,
				"When `scope` is defined in `@Reference` annotation, " +
					"the value of `indexed` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to true)!"
			);
			Assert.isTrue(
				!reference.faceted(),
				"When `scope` is defined in `@Reference` annotation, " +
					"the value of `faceted` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to true)!"
			);
			Assert.isTrue(
				reference.facetedPartially().value().isEmpty(),
				"When `scope` is defined in `@Reference` annotation, " +
					"the value of `facetedPartially` property is not taken into an account " +
					"(and thus it doesn't make sense to set it)!"
			);
			Assert.isTrue(
				ArrayUtils.isEmptyOrItsValuesNull(bucketedProperty),
				"When `scope` is defined in `@Reference` annotation, " +
					"the value of `bucketed` property is not taken into an account " +
					"(and thus it doesn't make sense to set it)!"
			);
			Assert.isTrue(
				reference.bucketedPartially().value().isEmpty(),
				"When `scope` is defined in `@Reference` annotation, " +
					"the value of `bucketedPartially` property is not taken into an account " +
					"(and thus it doesn't make sense to set it)!"
			);

			// 1) index types — must be set first so the components helper sees correct scope state.
			// 2) components + faceted-scope collection in a single pass — components depend on index
			//    types from step 1, faceted-scope collection has no ordering dependency.
			final EnumSet<Scope> facetedScopes = EnumSet.noneOf(Scope.class);
			for (ScopeReferenceSettings ss : scopedDefinition) {
				applyReferenceIndexType(
					editor, ss.indexed(), editor.getReferenceIndexType(ss.scope()), ss.scope()
				);
			}
			for (ScopeReferenceSettings ss : scopedDefinition) {
				final Scope scope = ss.scope();
				applyReferenceIndexedComponents(editor, ss.indexedComponents(), scope);
				// `facetedPartially` makes the reference faceted in its scope even without `faceted = true` - leaving
				// such a scope out would make step 3 drop the faceting and step 4 re-add it on every analysis
				if (ss.faceted() || !ss.facetedPartially().value().isEmpty()) {
					facetedScopes.add(scope);
				}
			}
			// 3) `facetedInScope` MUST be called before any per-scope `facetedPartiallyInScope` —
			// the builder's `facetedInScope` filters existing partial expressions to the scopes it's
			// passed, so a later partial call cannot recover dropped state.
			//
			// Fire only when the desired faceted-scope set differs from the current state so the
			// reconciliation is idempotent on repeat analysis but still narrows when the annotation
			// drops a previously faceted scope.
			final EnumSet<Scope> currentFacetedScopes = collectScopes(
				Scope.values(), editor::isFacetedInScope
			);
			if (!facetedScopes.equals(currentFacetedScopes)) {
				editor.facetedInScope(facetedScopes.toArray(Scope[]::new));
			}
			// 4) remaining per-scope settings — ordering between them is independent.
			for (ScopeReferenceSettings ss : scopedDefinition) {
				final Scope scope = ss.scope();
				applyPartialFaceting(editor, scope, ss.facetedPartially().value());
				applyBucketedHistograms(editor, scope, ss.bucketed());
				applyPartialBucketing(editor, scope, ss.bucketedPartially().value());
			}
		}
		applySearchableThroughModes(
			editor, searchableThrough,
			resolveSearchableThroughWeight(editor.getName(), reference.searchableThroughWeight(), scopedDefinition)
		);
	}

	/**
	 * Collects the complete annotation declaration. Scope entries replace the general LIVE declaration.
	 *
	 * @param name reference named in validation messages
	 * @param general zero or one general mode, used only without scope entries
	 * @param scopedDefinition per-scope declarations
	 * @return complete scope map of desired modes
	 */
	@Nonnull
	private static Map<Scope, ReferenceSearchMode> collectSearchableThroughModes(
		@Nonnull String name,
		@Nonnull ReferenceSearchMode[] general,
		@Nonnull ScopeReferenceSettings[] scopedDefinition
	) {
		final Map<Scope, ReferenceSearchMode> result = new EnumMap<>(Scope.class);
		final ReferenceSearchMode generalMode = readSearchableThroughMode(name, Scope.DEFAULT_SCOPE, general);
		if (scopedDefinition.length == 0) {
			if (generalMode != null) {
				result.put(Scope.DEFAULT_SCOPE, generalMode);
			}
		} else {
			Assert.isTrue(
				generalMode == null,
				"When `scope` is defined in a reference annotation, the general `searchableThrough` " +
					"property is not taken into account and must remain empty!"
			);
			for (final ScopeReferenceSettings settings : scopedDefinition) {
				final ReferenceSearchMode mode = readSearchableThroughMode(
					name, settings.scope(), settings.searchableThrough()
				);
				if (mode == null) {
					result.remove(settings.scope());
				} else {
					result.put(settings.scope(), mode);
				}
			}
		}
		return result;
	}

	/**
	 * Resolves the single ranking weight shared by all scopes. Without scope entries the general weight applies; with
	 * them, an entry whose weight differs from the default declares it, so an entry leaving the weight at its default
	 * does not reset a weight another entry declares. Entries declaring different weights ask for per-scope weights,
	 * which the single shared weight cannot hold, and are refused.
	 *
	 * @param name reference named in validation messages
	 * @param general weight of the general settings, used only when there are no scope entries
	 * @param scopedDefinition per-scope declarations
	 * @return shared ranking weight the annotation declares
	 * @throws InvalidSchemaMutationException when two scope entries declare different non-default weights
	 */
	@Nonnull
	private static BigDecimal resolveSearchableThroughWeight(
		@Nonnull String name,
		double general,
		@Nonnull ScopeReferenceSettings[] scopedDefinition
	) {
		if (scopedDefinition.length == 0) {
			return readAnnotationWeight(general, "Reference `" + name + "`");
		}
		final BigDecimal defaultWeight = ReferenceSchemaContract.DEFAULT_SEARCHABLE_THROUGH_WEIGHT;
		BigDecimal weight = defaultWeight;
		for (final ScopeReferenceSettings settings : scopedDefinition) {
			// compare normalized values, so that both signed zeros count as one weight
			final BigDecimal declared = readAnnotationWeight(
				settings.searchableThroughWeight(), "Reference `" + name + "`"
			);
			if (declared.compareTo(defaultWeight) != 0) {
				final BigDecimal alreadyDeclared = weight;
				Assert.isTrue(
					alreadyDeclared.compareTo(defaultWeight) == 0 || alreadyDeclared.compareTo(declared) == 0,
					() -> new InvalidSchemaMutationException(
						"Reference `" + name + "` declares different searchableThrough weights `" + alreadyDeclared +
							"` and `" + declared + "` in its scope entries! The weight is shared by all scopes, " +
							"so the entries must agree on it."
					)
				);
				weight = declared;
			}
		}
		return weight;
	}

	/**
	 * Converts an annotation's numeric member to the canonical schema decimal.
	 *
	 * @param weight annotation value represented as a double because annotation members cannot hold BigDecimal
	 * @param place schema place named in validation errors
	 * @return validated decimal produced by BigDecimal.valueOf
	 * @throws InvalidSchemaMutationException when the annotation declares an invalid ranking weight
	 */
	@Nonnull
	private static BigDecimal readAnnotationWeight(double weight, @Nonnull String place) {
		Assert.isTrue(
			Double.isFinite(weight),
			() -> new InvalidSchemaMutationException(place + " search weight must be finite!")
		);
		return AttributeSchemaContract.normalizeSearchWeight(BigDecimal.valueOf(weight), place);
	}

	/**
	 * Reads the optional annotation enum and refuses arrays that cannot represent a single mode.
	 *
	 * @param name reference named in validation messages
	 * @param scope scope named in validation messages
	 * @param modes zero or one declared mode
	 * @return declared mode, or null for none
	 */
	@Nullable
	private static ReferenceSearchMode readSearchableThroughMode(
		@Nonnull String name, @Nonnull Scope scope, @Nonnull ReferenceSearchMode[] modes
	) {
		Assert.isTrue(
			modes.length <= 1,
			() -> new InvalidSchemaMutationException(
				"Reference `" + name + "` declares more than one searchableThrough mode in scope `" + scope +
					"`! At most one mode may be declared."
			)
		);
		return modes.length == 0 ? null : modes[0];
	}

	/**
	 * Withdraws modes before index reconciliation so an annotation may remove both a mode and its required index.
	 *
	 * @param editor reference being reconciled
	 * @param desired complete desired scope map
	 */
	private static void withdrawSearchableThroughModes(
		@Nonnull ReferenceSchemaEditor<?> editor,
		@Nonnull Map<Scope, ReferenceSearchMode> desired
	) {
		final Set<Scope> withdrawn = EnumSet.noneOf(Scope.class);
		withdrawn.addAll(editor.getSearchableThroughInScopes().keySet());
		withdrawn.removeAll(desired.keySet());
		if (!withdrawn.isEmpty()) {
			editor.nonSearchableThroughInScope(withdrawn.toArray(Scope[]::new));
		}
	}

	/**
	 * Declares modes once index settings are ready and sets the shared weight, even when no scope declares a mode.
	 *
	 * @param editor reference being reconciled
	 * @param desired complete desired scope map
	 * @param weight shared ranking weight from the general settings or the scope entries
	 */
	private static void applySearchableThroughModes(
		@Nonnull ReferenceSchemaEditor<?> editor,
		@Nonnull Map<Scope, ReferenceSearchMode> desired,
		@Nonnull BigDecimal weight
	) {
		for (final Map.Entry<Scope, ReferenceSearchMode> entry : desired.entrySet()) {
			if (editor.getSearchableThrough(entry.getKey()) != entry.getValue()) {
				editor.searchableThroughInScope(entry.getValue(), entry.getKey());
			}
		}
		if (editor.getSearchableThroughWeight().compareTo(weight) != 0) {
			// with no scope supplied the mode is not declared anywhere - the call only sets the shared weight
			editor.searchableThroughInScope(ReferenceSearchMode.COMPOSITION, weight, Scope.NO_SCOPE);
		}
	}

	/**
	 * Reconciles the partial faceting of a reference in one scope with the annotation: applies the declared
	 * expression, or clears a stored one when the annotation declares none - otherwise the stored expression would
	 * keep narrowing the faceting of a reference the model facets fully.
	 *
	 * @param editor     the reference editor
	 * @param scope      the scope to reconcile
	 * @param expression the expression the annotation declares, empty when it declares none
	 */
	private static void applyPartialFaceting(
		@Nonnull ReferenceSchemaBuilder editor,
		@Nonnull Scope scope,
		@Nonnull String expression
	) {
		if (!expression.isEmpty()) {
			editor.facetedPartiallyInScope(scope, ExpressionFactory.parse(expression));
		} else if (editor.getFacetedPartiallyInScopes().containsKey(scope)) {
			editor.nonFacetedPartially(scope);
		}
	}

	/**
	 * Reconciles the partial bucketing of a reference in one scope with the annotation: applies the declared
	 * expression, or clears a stored one when the annotation declares none.
	 *
	 * @param editor     the reference editor
	 * @param scope      the scope to reconcile
	 * @param expression the expression the annotation declares, empty when it declares none
	 */
	private static void applyPartialBucketing(
		@Nonnull ReferenceSchemaBuilder editor,
		@Nonnull Scope scope,
		@Nonnull String expression
	) {
		if (!expression.isEmpty()) {
			editor.bucketedPartiallyInScope(scope, ExpressionFactory.parse(expression));
		} else if (editor.getBucketedPartiallyInScopes().containsKey(scope)) {
			editor.nonBucketedPartially(scope);
		}
	}

	/**
	 * Iterates over the {@link Histogram} array declared on a {@link Reference} or
	 * {@link ScopeReferenceSettings} annotation and emits one
	 * {@link ReferenceSchemaEditor#bucketedInScope} call per entry. Validates that each
	 * entry carries a non-blank {@code nameOfTheIndex} (blank histogram entries inside a
	 * non-empty array are rejected) and that names are unique within the (reference, scope)
	 * pair. A {@code null} entry inside a non-empty array is a programming error and surfaces
	 * as a {@link GenericEvitaInternalError}.
	 *
	 * @param editor     the reference schema editor to configure
	 * @param scope      the scope under which the histograms should be installed
	 * @param histograms the histogram annotation entries (may be empty)
	 */
	private static void applyBucketedHistograms(
		@Nonnull ReferenceSchemaEditor<?> editor,
		@Nonnull Scope scope,
		@Nullable Histogram[] histograms
	) {
		if (ArrayUtils.isEmptyOrItsValuesNull(histograms)) {
			return;
		}
		final Set<String> seenNames = CollectionUtils.createHashSet(histograms.length);
		for (final Histogram histogram : histograms) {
			// `isEmptyOrItsValuesNull` only short-circuits on all-null arrays; a mixed array
			// like `{validHistogram, null}` reaches this loop and would NPE on the next line.
			// Surface this as a programming-error (defensive-design rule) before dereferencing.
			if (histogram == null) {
				throw new GenericEvitaInternalError(
					"Reference '" + editor.getName() + "' declares a null @Histogram entry — null " +
						"histogram entries inside a non-empty array are not allowed."
				);
			}
			final String bucketedIndexName = histogram.nameOfTheIndex();
			if (bucketedIndexName.isBlank()) {
				throw new InvalidSchemaMutationException(
					"Reference '" + editor.getName() + "' declares a @Histogram with a blank " +
						"nameOfTheIndex — blank histogram entries inside a non-empty array " +
						"are not allowed."
				);
			}
			if (!seenNames.add(bucketedIndexName)) {
				throw new InvalidSchemaMutationException(
					"Reference '" + editor.getName() + "' declares histogram index name '" +
						bucketedIndexName + "' more than once in scope " + scope +
						" — names must be unique within a (reference, scope)."
				);
			}
			final String bucketedValueExpr = histogram.value().value();
			final String assignedWhenExpr = histogram.assignedWhen().value();
			editor.bucketedInScope(
				scope,
				bucketedIndexName,
				bucketedValueExpr.isEmpty() ? null : ExpressionFactory.parse(bucketedValueExpr),
				assignedWhenExpr.isEmpty() ? null : ExpressionFactory.parse(assignedWhenExpr)
			);
		}
	}

	/**
	 * Configures scope-aware properties (`indexed`, `indexedComponents`, `faceted`, per-scope
	 * `facetedPartially`) on a {@link ReflectedReference}-driven editor.
	 *
	 * Behavior contract — see {@link ReflectedReference#scope()}:
	 *
	 * - When `reference.scope()` is empty, the general settings are applied to {@link Scope#DEFAULT_SCOPE}.
	 *   `faceted` honors {@link InheritableBoolean} ({@link InheritableBoolean#INHERITED} leaves the
	 *   editor untouched).
	 * - When `reference.scope()` is non-empty, the per-scope settings completely replace what the
	 *   general settings would otherwise produce. The general `faceted` value is asserted to be
	 *   {@link InheritableBoolean#FALSE}.
	 *
	 * Note on `indexed`/`indexedComponents` asymmetry vs {@link Reference}: there is no Assert that
	 * `reference.indexed() == NONE` or that `reference.indexedComponents()` was left at its default
	 * in the scope branch. {@link ReflectedReference#indexed()} defaults to
	 * {@link ReferenceIndexType#FOR_FILTERING} and {@link ReflectedReference#indexedComponents()}
	 * defaults to `{REFERENCED_ENTITY}` — both positive defaults reflecting the common case.
	 * Asserting against those defaults would force every `scope = {…}` user to write a redundant
	 * override. The general values are therefore silently dropped when scope settings are present —
	 * this is intentional and documented on `@ReflectedReference#scope()`.
	 *
	 * Note on `bucketed`/`bucketedPartially`: these have no general-level counterpart on
	 * {@link ReflectedReference} (they exist only on {@link ScopeReferenceSettings}). The current
	 * analyzer does not propagate them from the per-scope settings to reflected references; this is
	 * preserved here unchanged.
	 */
	private static void applyReflectedReferenceScopedProperties(
		@Nonnull ReflectedReferenceSchemaBuilder editor,
		@Nonnull ReflectedReference reference
	) {
		final ScopeReferenceSettings[] scopedDefinition = reference.scope();
		final Map<Scope, ReferenceSearchMode> searchableThrough = collectSearchableThroughModes(
			editor.getName(), reference.searchableThrough(), scopedDefinition
		);
		withdrawSearchableThroughModes(editor, searchableThrough);
		if (ArrayUtils.isEmptyOrItsValuesNull(scopedDefinition)) {
			// general settings apply to DEFAULT_SCOPE
			final ReferenceIndexType currentIndexType = editor.isIndexedInherited() ?
				null : editor.getReferenceIndexType(Scope.DEFAULT_SCOPE);
			applyReferenceIndexType(editor, reference.indexed(), currentIndexType, null);

			applyReferenceIndexedComponents(editor, reference.indexedComponents(), Scope.DEFAULT_SCOPE);

			// inherited state (null) must differ from both TRUE and FALSE so the editor call fires
			// and converts the reflected reference to an explicit value
			final Boolean facetedInScope = editor.isFacetedInherited() ?
				null : editor.isFacetedInScope(Scope.DEFAULT_SCOPE);
			if (reference.faceted() == InheritableBoolean.TRUE && !Boolean.TRUE.equals(facetedInScope)) {
				editor.faceted();
			} else if (reference.faceted() == InheritableBoolean.FALSE && !Boolean.FALSE.equals(facetedInScope)) {
				editor.nonFaceted();
			}
		} else {
			// per-scope settings COMPLETELY REPLACE general settings.
			// `indexed` and `indexedComponents` are intentionally NOT asserted here — see method javadoc.
			Assert.isTrue(
				reference.faceted() == InheritableBoolean.FALSE,
				"When `scope` is defined in `@ReflectedReference` annotation, " +
					"the value of `faceted` property of reflected reference `" + reference + "` is not taken " +
					"into an account (and thus it doesn't make sense to set it to true)!"
			);

			// 1) index types — must be set first so the components helper sees correct scope state.
			// 2) components + faceted-scope collection in a single pass — components depend on index
			//    types from step 1, faceted-scope collection has no ordering dependency.
			final EnumSet<Scope> facetedScopes = EnumSet.noneOf(Scope.class);
			for (ScopeReferenceSettings ss : scopedDefinition) {
				final ReferenceIndexType currentIndexType = editor.isIndexedInherited() ?
					null : editor.getReferenceIndexType(ss.scope());
				applyReferenceIndexType(editor, ss.indexed(), currentIndexType, ss.scope());
			}
			final boolean facetedInherited = editor.isFacetedInherited();
			for (ScopeReferenceSettings ss : scopedDefinition) {
				final Scope scope = ss.scope();
				applyReferenceIndexedComponents(editor, ss.indexedComponents(), scope);
				if (ss.faceted() && (facetedInherited || !editor.isFacetedInScope(scope))) {
					facetedScopes.add(scope);
				}
			}
			// 3) `facetedInScope` MUST be called before per-scope `facetedPartiallyInScope` — the
			// builder's `facetedInScope` filters existing partial expressions to the scopes it's
			// passed. If no scope opts in, force the editor out of inherited mode so the reflected
			// reference doesn't pick up the source's facetedPartially expression (whose direction-
			// specific paths would resolve to the wrong entity type).
			if (!facetedScopes.isEmpty()) {
				editor.facetedInScope(facetedScopes.toArray(Scope[]::new));
			} else if (facetedInherited) {
				editor.nonFaceted();
			}
			// 4) facetedPartially per scope.
			for (ScopeReferenceSettings ss : scopedDefinition) {
				final String fpExpr = ss.facetedPartially().value();
				if (!fpExpr.isEmpty()) {
					editor.facetedPartiallyInScope(ss.scope(), ExpressionFactory.parse(fpExpr));
				}
			}
		}
		applySearchableThroughModes(
			editor, searchableThrough,
			resolveSearchableThroughWeight(editor.getName(), reference.searchableThroughWeight(), scopedDefinition)
		);
	}

	/**
	 * Configures entity-level scope-aware properties (`unique`, `filterable`, `sortable`) from
	 * {@link Attribute} annotation onto the given editor.
	 *
	 * Behavior contract — see {@link Attribute#scope()}:
	 *
	 * - When `attributeAnnotation.scope()` is empty, the general settings apply to
	 *   {@link Scope#DEFAULT_SCOPE} only.
	 * - When `attributeAnnotation.scope()` is non-empty, the per-scope settings completely replace
	 *   what the general settings would otherwise produce; asserts ensure general scope-aware values
	 *   stayed at their (neutral) defaults.
	 */
	private static void applyAttributeScopedProperties(
		@Nonnull AttributeSchemaEditor<?> editor,
		@Nonnull Attribute attributeAnnotation
	) {
		final ScopeAttributeSettings[] scopedDefinition = attributeAnnotation.scope();
		if (ArrayUtils.isEmptyOrItsValuesNull(scopedDefinition)) {
			// unique - reconcile DEFAULT_SCOPE with annotation enum
			final AttributeUniquenessType currentUniqueType = editor.getUniquenessType(Scope.DEFAULT_SCOPE);
			if (attributeAnnotation.unique() == AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION &&
				currentUniqueType != AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION) {
				editor.unique();
			} else if (attributeAnnotation.unique() == AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE &&
				currentUniqueType != AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE) {
				editor.uniqueWithinLocale();
			} else if (attributeAnnotation.unique() == AttributeUniquenessType.NOT_UNIQUE &&
				currentUniqueType != AttributeUniquenessType.NOT_UNIQUE) {
				editor.nonUniqueInScope(Scope.DEFAULT_SCOPE);
			}
			// filterable - reconcile DEFAULT_SCOPE with annotation
			if (attributeAnnotation.filterable() && !editor.isFilterableInScope(Scope.DEFAULT_SCOPE)) {
				editor.filterable();
			} else if (!attributeAnnotation.filterable() && editor.isFilterableInScope(Scope.DEFAULT_SCOPE)) {
				editor.nonFilterableInScope(Scope.DEFAULT_SCOPE);
			}
			// sortable - reconcile DEFAULT_SCOPE with annotation
			if (attributeAnnotation.sortable() && !editor.isSortableInScope(Scope.DEFAULT_SCOPE)) {
				editor.sortable();
			} else if (!attributeAnnotation.sortable() && editor.isSortableInScope(Scope.DEFAULT_SCOPE)) {
				editor.nonSortableInScope(Scope.DEFAULT_SCOPE);
			}
			// accelerators - reconcile DEFAULT_SCOPE with annotation
			reconcileAccelerators(
				editor, Scope.DEFAULT_SCOPE, toAcceleratorSet(attributeAnnotation.acceleratedFor())
			);
			// searchable - reconcile DEFAULT_SCOPE with annotation
			if (attributeAnnotation.searchable() && !editor.isSearchableInScope(Scope.DEFAULT_SCOPE)) {
				editor.searchable();
			} else if (!attributeAnnotation.searchable() && editor.isSearchableInScope(Scope.DEFAULT_SCOPE)) {
				editor.nonSearchableInScope(Scope.DEFAULT_SCOPE);
			}
		} else {
			Assert.isTrue(
				attributeAnnotation.unique() == AttributeUniquenessType.NOT_UNIQUE,
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `unique` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to any value)!"
			);
			Assert.isTrue(
				!attributeAnnotation.filterable(),
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `filterable` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to true)!"
			);
			Assert.isTrue(
				!attributeAnnotation.sortable(),
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `sortable` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to true)!"
			);
			Assert.isTrue(
				attributeAnnotation.acceleratedFor().length == 0,
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `acceleratedFor` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to any value)!"
			);
			Assert.isTrue(
				!attributeAnnotation.searchable(),
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `searchable` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to true)!"
			);

			// unique - reconcile per-scope from a single pre-mutation snapshot. Both
			// `uniqueInScope` and `uniqueWithinLocaleInScope` emit a SetAttributeSchemaUniqueMutation
			// that replaces the whole uniqueness map, and combineWith keeps only the last of them -
			// so emitting both would let one silently clobber the other. A single full-replacement
			// call for the requested kind already expresses the complete desired state (it clears
			// the opposite kind as well). Mixing both kinds across scopes on one attribute cannot be
			// expressed by these kind-specific setters and is surfaced rather than silently corrupted.
			final EnumSet<Scope> desiredUniqueScopes = collectScopesByUnique(
				scopedDefinition, AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION
			);
			final EnumSet<Scope> desiredUniqueLocaleScopes = collectScopesByUnique(
				scopedDefinition, AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE
			);
			final EnumSet<Scope> currentUniqueScopes = collectScopes(
				Scope.values(), s -> editor.getUniquenessType(s) == AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION
			);
			final EnumSet<Scope> currentUniqueLocaleScopes = collectScopes(
				Scope.values(), s -> editor.getUniquenessType(s) == AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE
			);
			if (!desiredUniqueScopes.equals(currentUniqueScopes) ||
				!desiredUniqueLocaleScopes.equals(currentUniqueLocaleScopes)) {
				if (desiredUniqueLocaleScopes.isEmpty()) {
					editor.uniqueInScope(desiredUniqueScopes.toArray(Scope[]::new));
				} else if (desiredUniqueScopes.isEmpty()) {
					editor.uniqueWithinLocaleInScope(desiredUniqueLocaleScopes.toArray(Scope[]::new));
				} else {
					throw new GenericEvitaInternalError(
						"Attribute `" + editor.getName() + "` mixes `UNIQUE_WITHIN_COLLECTION` and " +
							"`UNIQUE_WITHIN_COLLECTION_LOCALE` uniqueness across scopes, which the class " +
							"schema analyzer cannot apply within a single mutation."
					);
				}
			}
			// filterable - reconcile per-scope desired set
			final EnumSet<Scope> desiredFilterableScopes = collectScopesByPredicate(
				scopedDefinition, ScopeAttributeSettings::filterable
			);
			final EnumSet<Scope> currentFilterableScopes = collectScopes(
				Scope.values(), editor::isFilterableInScope
			);
			if (!desiredFilterableScopes.equals(currentFilterableScopes)) {
				editor.filterableInScope(desiredFilterableScopes.toArray(Scope[]::new));
			}
			// sortable - reconcile per-scope desired set
			final EnumSet<Scope> desiredSortableScopes = collectScopesByPredicate(
				scopedDefinition, ScopeAttributeSettings::sortable
			);
			final EnumSet<Scope> currentSortableScopes = collectScopes(
				Scope.values(), editor::isSortableInScope
			);
			if (!desiredSortableScopes.equals(currentSortableScopes)) {
				editor.sortableInScope(desiredSortableScopes.toArray(Scope[]::new));
			}
			// accelerators - reconcile every scope, a scope not listed declares none
			for (final Scope scope : Scope.values()) {
				reconcileAccelerators(editor, scope, collectAcceleratorsOfScope(scopedDefinition, scope));
			}
			// searchable - reconcile per-scope desired set
			final EnumSet<Scope> desiredSearchableScopes = collectScopesByPredicate(
				scopedDefinition, ScopeAttributeSettings::searchable
			);
			final EnumSet<Scope> currentSearchableScopes = collectScopes(
				Scope.values(), editor::isSearchableInScope
			);
			if (!desiredSearchableScopes.equals(currentSearchableScopes)) {
				editor.searchableInScope(desiredSearchableScopes.toArray(Scope[]::new));
			}
		}
	}

	/**
	 * Makes the accelerators the editor declares in `scope` exactly the `desired` ones: declares the missing ones and
	 * withdraws the ones the annotation no longer lists, leaving the editor untouched when both sets agree.
	 */
	private static void reconcileAccelerators(
		@Nonnull AttributeSchemaEditor<?> editor,
		@Nonnull Scope scope,
		@Nonnull EnumSet<AttributeFilterAccelerator> desired
	) {
		final Set<AttributeFilterAccelerator> current = editor.getAcceleratorsInScope(scope);
		final EnumSet<AttributeFilterAccelerator> missing = EnumSet.copyOf(desired);
		missing.removeAll(current);
		if (!missing.isEmpty()) {
			editor.acceleratedForInScope(scope, missing.toArray(AttributeFilterAccelerator[]::new));
		}
		final EnumSet<AttributeFilterAccelerator> withdrawn = EnumSet.noneOf(AttributeFilterAccelerator.class);
		withdrawn.addAll(current);
		withdrawn.removeAll(desired);
		if (!withdrawn.isEmpty()) {
			editor.nonAcceleratedForInScope(scope, withdrawn.toArray(AttributeFilterAccelerator[]::new));
		}
	}

	/**
	 * Returns the accelerators the {@link ScopeAttributeSettings} entries for `scope` list, united when the scope is
	 * listed more than once.
	 */
	@Nonnull
	private static EnumSet<AttributeFilterAccelerator> collectAcceleratorsOfScope(
		@Nonnull ScopeAttributeSettings[] scopedDefinition,
		@Nonnull Scope scope
	) {
		final EnumSet<AttributeFilterAccelerator> result = EnumSet.noneOf(AttributeFilterAccelerator.class);
		for (final ScopeAttributeSettings settings : scopedDefinition) {
			if (settings.scope() == scope) {
				result.addAll(toAcceleratorSet(settings.acceleratedFor()));
			}
		}
		return result;
	}

	/**
	 * Converts the accelerators listed in an annotation to a set.
	 */
	@Nonnull
	private static EnumSet<AttributeFilterAccelerator> toAcceleratorSet(
		@Nonnull AttributeFilterAccelerator[] accelerators
	) {
		final EnumSet<AttributeFilterAccelerator> result = EnumSet.noneOf(AttributeFilterAccelerator.class);
		Collections.addAll(result, accelerators);
		return result;
	}

	/**
	 * Returns the {@link EnumSet} of scopes for which the predicate is `true`.
	 */
	@Nonnull
	private static EnumSet<Scope> collectScopes(
		@Nonnull Scope[] scopes,
		@Nonnull Predicate<Scope> predicate
	) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		for (final Scope scope : scopes) {
			if (predicate.test(scope)) {
				result.add(scope);
			}
		}
		return result;
	}

	/**
	 * Returns the {@link EnumSet} of scopes in `scopedDefinition` whose predicate is `true`.
	 */
	@Nonnull
	private static EnumSet<Scope> collectScopesByPredicate(
		@Nonnull ScopeAttributeSettings[] scopedDefinition,
		@Nonnull Predicate<ScopeAttributeSettings> predicate
	) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		for (final ScopeAttributeSettings settings : scopedDefinition) {
			if (predicate.test(settings)) {
				result.add(settings.scope());
			}
		}
		return result;
	}

	/**
	 * Returns the {@link EnumSet} of scopes in `scopedDefinition` whose `unique()` matches
	 * `target`.
	 */
	@Nonnull
	private static EnumSet<Scope> collectScopesByUnique(
		@Nonnull ScopeAttributeSettings[] scopedDefinition,
		@Nonnull AttributeUniquenessType target
	) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		for (final ScopeAttributeSettings settings : scopedDefinition) {
			if (settings.unique() == target) {
				result.add(settings.scope());
			}
		}
		return result;
	}

	/**
	 * Configures global-level scope-aware property (`uniqueGlobally`) from {@link Attribute}
	 * annotation onto the given catalog/global editor. Counterpart to
	 * {@link #applyAttributeScopedProperties} for the catalog-side `uniqueGlobally` knob.
	 */
	private static void applyGlobalAttributeScopedProperties(
		@Nonnull GlobalAttributeSchemaEditor<?> editor,
		@Nonnull Attribute attributeAnnotation
	) {
		final ScopeAttributeSettings[] scopedDefinition = attributeAnnotation.scope();
		if (ArrayUtils.isEmptyOrItsValuesNull(scopedDefinition)) {
			// uniqueGlobally - reconcile DEFAULT_SCOPE with annotation enum
			final GlobalAttributeUniquenessType currentGlobalUniqueType =
				editor.getGlobalUniquenessType(Scope.DEFAULT_SCOPE);
			if (attributeAnnotation.uniqueGlobally() == GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG &&
				currentGlobalUniqueType != GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG) {
				editor.uniqueGlobally();
			} else if (attributeAnnotation.uniqueGlobally() == GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE &&
				currentGlobalUniqueType != GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE) {
				editor.uniqueGloballyWithinLocale();
			} else if (attributeAnnotation.uniqueGlobally() == GlobalAttributeUniquenessType.NOT_UNIQUE &&
				currentGlobalUniqueType != GlobalAttributeUniquenessType.NOT_UNIQUE) {
				editor.nonUniqueGloballyInScope(Scope.DEFAULT_SCOPE);
			}
		} else {
			Assert.isTrue(
				attributeAnnotation.uniqueGlobally() == GlobalAttributeUniquenessType.NOT_UNIQUE,
				"When `scope` is defined in `@Attribute` annotation, " +
					"the value of `uniqueGlobally` property is not taken into an account " +
					"(and thus it doesn't make sense to set it to any value)!"
			);
			// uniqueGlobally per-scope - reconcile from a single pre-mutation snapshot. As with
			// entity-level uniqueness, both global setters emit a full-replacement mutation that
			// combineWith collapses to the last one, so a single call for the requested kind
			// expresses the complete desired state (clearing the opposite kind too). Mixing both
			// global kinds across scopes is surfaced rather than silently corrupted.
			final EnumSet<Scope> desiredUniqueGloballyScopes = collectScopesByUniqueGlobally(
				scopedDefinition, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
			);
			final EnumSet<Scope> desiredUniqueGloballyLocaleScopes = collectScopesByUniqueGlobally(
				scopedDefinition, GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE
			);
			final EnumSet<Scope> currentUniqueGloballyScopes = collectScopes(
				Scope.values(), s -> editor.getGlobalUniquenessType(s) == GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG
			);
			final EnumSet<Scope> currentUniqueGloballyLocaleScopes = collectScopes(
				Scope.values(), s -> editor.getGlobalUniquenessType(s) == GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE
			);
			if (!desiredUniqueGloballyScopes.equals(currentUniqueGloballyScopes) ||
				!desiredUniqueGloballyLocaleScopes.equals(currentUniqueGloballyLocaleScopes)) {
				if (desiredUniqueGloballyLocaleScopes.isEmpty()) {
					editor.uniqueGloballyInScope(desiredUniqueGloballyScopes.toArray(Scope[]::new));
				} else if (desiredUniqueGloballyScopes.isEmpty()) {
					editor.uniqueGloballyWithinLocaleInScope(
						desiredUniqueGloballyLocaleScopes.toArray(Scope[]::new)
					);
				} else {
					throw new GenericEvitaInternalError(
						"Attribute `" + editor.getName() + "` mixes `UNIQUE_WITHIN_CATALOG` and " +
							"`UNIQUE_WITHIN_CATALOG_LOCALE` global uniqueness across scopes, which the " +
							"class schema analyzer cannot apply within a single mutation."
					);
				}
			}
		}
	}

	/**
	 * Returns the {@link EnumSet} of scopes in `scopedDefinition` whose `uniqueGlobally()`
	 * matches `target`.
	 */
	@Nonnull
	private static EnumSet<Scope> collectScopesByUniqueGlobally(
		@Nonnull ScopeAttributeSettings[] scopedDefinition,
		@Nonnull GlobalAttributeUniquenessType target
	) {
		final EnumSet<Scope> result = EnumSet.noneOf(Scope.class);
		for (final ScopeAttributeSettings settings : scopedDefinition) {
			if (settings.uniqueGlobally() == target) {
				result.add(settings.scope());
			}
		}
		return result;
	}

	/**
	 * Creates MemberAccessor instances for all record components in the target class.
	 *
	 * @param targetClass the record class to extract components from
	 * @return stream of MemberAccessor instances for each record component
	 */
	@Nonnull
	private static Stream<MemberAccessor> getRecordComponentAccessors(@Nonnull Class<?> targetClass) {
		return Arrays.stream(targetClass.getRecordComponents())
			.map(RecordComponentMemberAccessor::new);
	}

	/**
	 * Returns the appropriate type from a member, handling enums specially for attributes.
	 * Enums are represented as String type in the schema.
	 *
	 * @param modelClass the model class context
	 * @param member     the member accessor to extract type from
	 * @return the resolved type, with enums converted to String
	 */
	@Nonnull
	private static Class<?> getReturnedTypeFromMember(@Nonnull Class<?> modelClass, @Nonnull MemberAccessor member) {
		final Class<?> theType = member.getType(modelClass);
		if (theType.isEnum()) {
			return String.class;
		}
		return theType;
	}

	public ClassSchemaAnalyzer(
		@Nonnull Class<?> modelClass,
		@Nonnull ReflectionLookup reflectionLookup
	) {
		this(
			modelClass,
			(referenceName, aClass) -> aClass,
			reflectionLookup,
			null
		);
	}

	public ClassSchemaAnalyzer(
		@Nonnull Class<?> modelClass,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nonnull SchemaPostProcessor postProcessor
	) {
		this(modelClass, (referenceName, aClass) -> aClass, reflectionLookup, postProcessor);
	}

	public ClassSchemaAnalyzer(
		@Nonnull Class<?> modelClass,
		@Nonnull BiFunction<String, Class<?>, Class<?>> subClassResolver,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nullable SchemaPostProcessor postProcessor
	) {
		this.modelClass = modelClass;
		this.subClassResolver = subClassResolver;
		this.reflectionLookup = reflectionLookup;
		this.postProcessor = postProcessor;
	}

	/**
	 * Method analyzes the entity model class and alters the catalog and entity schema within passed write session
	 * accordingly.
	 *
	 * @param session write Evita session
	 * @throws InvalidSchemaMutationException when entity model contains errors
	 */
	@Nonnull
	public AnalysisResult analyze(@Nonnull EvitaSessionContract session) throws SchemaClassInvalidException {
		final CatalogSchemaBuilder catalogBuilder = session.getCatalogSchema().openForWrite();
		return analyze(session, catalogBuilder);
	}

	/**
	 * Method analyzes the entity model class and alters the catalog and entity schema within passed write session
	 * accordingly.
	 *
	 * @param session        write Evita session
	 * @param catalogBuilder catalog schema builder
	 * @throws InvalidSchemaMutationException when entity model contains errors
	 */
	@Nonnull
	public AnalysisResult analyze(@Nonnull EvitaSessionContract session, @Nonnull CatalogSchemaBuilder catalogBuilder) {
		final AtomicReference<String> entityName = new AtomicReference<>();
		try {
			final List<Entity> entityAnnotations = this.reflectionLookup.getClassAnnotations(
				this.modelClass, Entity.class
			);
			// use only the most specific annotation only
			if (!entityAnnotations.isEmpty()) {
				final Entity entityAnnotation = entityAnnotations.get(0);
				// locate / create the entity schema
				entityName.set(getNameOrElse(entityAnnotation.name(), this.modelClass::getSimpleName));
				final EntitySchemaBuilder entityBuilder = session.getEntitySchema(entityName.get())
					.map(SealedEntitySchema::openForWrite)
					.map(it -> it.cooperatingWith(() -> catalogBuilder))
					.orElseGet(() -> {
						final AtomicReference<EntitySchemaBuilder> capture = new AtomicReference<>();
						catalogBuilder.withEntitySchema(entityName.get(), capture::set);
						return capture.get();
					});

				if (!entityAnnotation.description().isBlank() &&
					isStringNotEqual(entityBuilder.getDescription(), entityAnnotation.description())
				) {
					entityBuilder.withDescription(entityAnnotation.description());
				}
				if (!entityAnnotation.deprecated().isBlank() &&
					isStringNotEqual(entityBuilder.getDeprecationNotice(), entityAnnotation.deprecated())
				) {
					entityBuilder.deprecated(entityAnnotation.deprecated());
				}
				if (!ArrayUtils.isEmpty(entityAnnotation.allowedLocales())) {
					final Set<Locale> existingLocales = entityBuilder.getLocales();
					final Locale[] newLocales = Arrays.stream(entityAnnotation.allowedLocales())
						.map(Locale::forLanguageTag)
						.filter(locale -> !existingLocales.contains(locale))
						.toArray(Locale[]::new);
					if (newLocales.length > 0) {
						entityBuilder.withLocale(newLocales);
					}
				}
				// analyze all members (methods, fields, or record components)
				analyzeMembers(catalogBuilder, entityBuilder);

				// define sortable attribute compounds
				defineSortableAttributeCompounds(this.modelClass, entityBuilder);

				// if the schema consumer is available invoke it
				ofNullable(this.postProcessor)
					.ifPresent(it -> it.postProcess(catalogBuilder, entityBuilder));

				// define evolution mode - if no currencies or locales definition were found - let them fill up in runtime
				final Set<EvolutionMode> existingEvolutionMode = entityBuilder.getEvolutionMode();
				final Set<EvolutionMode> newEvolutionMode = Set.of(entityAnnotation.allowedEvolution());
				if (!existingEvolutionMode.equals(newEvolutionMode)) {
					entityBuilder.verifySchemaButAllow(entityAnnotation.allowedEvolution());
				}

				// entity-level conflict resolution - only set an explicit resolution; while the annotation is
				// inherited (the default) leave any pre-existing resolution untouched, mirroring how the other
				// facets treat their default value as "don't touch"
				final EntityConflictResolution conflictResolution = entityAnnotation.conflictResolution();
				if (!conflictResolution.inherited()) {
					final EnumSet<GranularConflictPolicy> granularity = EnumSet.noneOf(GranularConflictPolicy.class);
					Collections.addAll(granularity, conflictResolution.granularity());
					final ConflictResolution resolution = new ConflictResolution(conflictResolution.policy(), granularity);
					if (!entityBuilder.getConflictResolution().map(resolution::equals).orElse(false)) {
						entityBuilder.withConflictResolution(resolution);
					}
				}

				// now return the mutations that needs to be done
				return new AnalysisResult(
					entityName.get(),
					catalogBuilder.toMutation()
						.stream()
						.flatMap(it -> Arrays.stream(it.getSchemaMutations()))
						.toArray(LocalCatalogSchemaMutation[]::new),
					entityBuilder.toMutation().stream().toArray(LocalCatalogSchemaMutation[]::new)
				);
			}
		} catch (RuntimeException ex) {
			throw new SchemaClassInvalidException(
				this.modelClass, ex
			);
		}
		if (entityName.get() == null) {
			throw new EvitaInvalidUsageException(
				"No entity schema name found on class. You need to declare `@Entity` annotation on the class."
			);
		} else {
			return new AnalysisResult(entityName.get());
		}
	}

	/**
	 * Checks if a reference with the given name is already defined and throws if so.
	 * If not already defined, registers the reference as defined.
	 *
	 * @param referenceName the name of the reference to check
	 * @param definer       the string representation of the defining element (method, field, or record component)
	 * @throws InvalidSchemaMutationException if the reference is already defined
	 */
	private void checkDuplicateReference(@Nonnull String referenceName, @Nonnull String definer) {
		if (this.referencesDefined.containsKey(referenceName)) {
			throw new InvalidSchemaMutationException(
				"Entity model already defines reference `" + referenceName + "` in `" +
					this.referencesDefined.get(referenceName) + "`!"
			);
		}
		this.referencesDefined.put(referenceName, definer);
	}

	/**
	 * Determines the processing priority for a member based on its annotations.
	 * Members with "reference" annotations (ending with Ref suffix) that depend on
	 * "defining" annotations are assigned higher priority values and processed later.
	 *
	 * @param member the member to classify
	 * @return processing priority (0 = defining annotations, 1 = reference annotations)
	 */
	private static int getMemberProcessingPriority(@Nonnull MemberAccessor member) {
		return member.hasAnyOf(DEPENDENT_ANNOTATIONS) ? 1 : 0;
	}

	/**
	 * Analyzes all members of the model class for entity schema annotations.
	 * Unifies the processing of methods, fields, and record components using the MemberAccessor abstraction.
	 * Members are sorted by processing priority before iteration to ensure that defining annotations
	 * (like @Reference) are processed before reference annotations (like @ReferenceRef).
	 *
	 * @param catalogBuilder the catalog schema builder
	 * @param entityBuilder  the entity schema builder
	 * @throws InvalidSchemaMutationException when an annotated schema definition is invalid
	 */
	private void analyzeMembers(
		@Nonnull CatalogSchemaBuilder catalogBuilder,
		@Nonnull EntitySchemaBuilder entityBuilder
	) {
		// Sort members by processing priority before iterating
		// Priority 0: Defining annotations (@Reference, @Attribute, etc.) - processed first
		// Priority 1: Reference annotations (@ReferenceRef, @AttributeRef, etc.) - processed last
		getAllMemberAccessors(this.modelClass)
			.sorted(Comparator.comparingInt(ClassSchemaAnalyzer::getMemberProcessingPriority))
			.forEach(member -> {
				// Primary key
				final PrimaryKey primaryKeyAnnotation = member.getAnnotation(PrimaryKey.class);
				if (primaryKeyAnnotation != null) {
					definePrimaryKey(entityBuilder, primaryKeyAnnotation);
				}

				// Attribute
				final Attribute attributeAnnotation = member.getAnnotation(Attribute.class);
				if (attributeAnnotation != null) {
					final String attributeName = getNameOrElse(attributeAnnotation.name(), member::getName);
					final Class<?> returnedType = verifyAttributeType(
						attributeName, getReturnedTypeFromMember(this.modelClass, member)
					);
					@SuppressWarnings("unchecked") final Class<? extends Serializable> attributeType = (Class<? extends Serializable>) returnedType;
					final Serializable defaultValue = member.getDefaultValue(this.modelClass);
					defineAttribute(
						catalogBuilder, entityBuilder, attributeAnnotation, attributeName,
						member.getDefiner(), attributeType, defaultValue, this.attributesDefined
					);
				}

				// Associated data
				final AssociatedData associatedDataAnnotation = member.getAnnotation(AssociatedData.class);
				if (associatedDataAnnotation != null) {
					final String associatedDataName = getNameOrElse(
						associatedDataAnnotation.name(), member::getName
					);
					final Class<?> associatedDataType = member.getType(this.modelClass);
					@SuppressWarnings("unchecked") final Class<? extends Serializable> typedAssociatedDataType =
						(Class<? extends Serializable>) associatedDataType;
					defineAssociatedData(
						entityBuilder, associatedDataAnnotation, associatedDataName,
						member.getDefiner(), typedAssociatedDataType
					);
				}

				// Reference
				final Reference referenceAnnotation = member.getAnnotation(Reference.class);
				if (referenceAnnotation != null) {
					final String referenceName = getNameOrElse(referenceAnnotation.name(), member::getName);
					final Class<?> referenceType = member.getType(this.modelClass);
					defineReference(
						entityBuilder, referenceAnnotation, referenceName, member.getDefiner(),
						this.subClassResolver.apply(referenceName, referenceType)
					);
				}

				// Reflected reference
				final ReflectedReference reflectedReferenceAnnotation = member.getAnnotation(ReflectedReference.class);
				if (reflectedReferenceAnnotation != null) {
					final String referenceName = getNameOrElse(
						reflectedReferenceAnnotation.name(), member::getName
					);
					final Class<?> referenceType = member.getType(this.modelClass);
					defineReflectedReference(
						entityBuilder, reflectedReferenceAnnotation, referenceName, member.getDefiner(),
						this.subClassResolver.apply(referenceName, referenceType)
					);
				}

				// Reference ref (only relevant for methods, but harmless for others)
				final ReferenceRef referenceRefAnnotation = member.getAnnotation(ReferenceRef.class);
				if (referenceRefAnnotation != null) {
					final String referenceName = getNameOrElse(referenceRefAnnotation.value(), member::getName);
					final Class<?> referenceType = member.getType(this.modelClass);
					final ReferenceSchemaContract existingReference = entityBuilder.getReferenceOrThrowException(
						referenceName
					);
					if (existingReference instanceof ReflectedReferenceSchemaContract rrsc) {
						defineReflectedReference(
							entityBuilder,
							rrsc,
							this.subClassResolver.apply(referenceName, referenceType)
						);
					} else {
						defineReference(
							entityBuilder,
							existingReference,
							this.subClassResolver.apply(referenceName, referenceType)
						);
					}
				}

				// Parent entity
				if (member.getAnnotation(ParentEntity.class) != null) {
					defineHierarchy(entityBuilder);
				}

				// Price for sale
				final PriceForSale priceForSaleAnnotation = member.getAnnotation(PriceForSale.class);
				if (priceForSaleAnnotation != null) {
					definePrice(entityBuilder, priceForSaleAnnotation);
				}
			});
	}

	/**
	 * Method defines that entity will (not) have primary key generated according to {@link PrimaryKey} annotation.
	 */
	private void definePrimaryKey(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull PrimaryKey primaryKeyAnnotation
	) {
		Assert.isTrue(
			!this.primaryKeyDefined,
			"Class `" + this.modelClass + "` contains multiple methods marked with `@PrimaryKey` annotation," +
				" which is not allowed!"
		);
		this.primaryKeyDefined = true;
		// only set if the auto-generate setting differs
		if (primaryKeyAnnotation.autoGenerate() && !entityBuilder.isWithGeneratedPrimaryKey()) {
			entityBuilder.withGeneratedPrimaryKey();
		} else if (!primaryKeyAnnotation.autoGenerate() && entityBuilder.isWithGeneratedPrimaryKey()) {
			entityBuilder.withoutGeneratedPrimaryKey();
		}
	}

	/**
	 * Method defines that entity contains price definitions according to {@link PriceForSale} annotation.
	 */
	private void definePrice(@Nonnull EntitySchemaBuilder entityBuilder, @Nonnull PriceForSale sellingPriceAnnotation) {
		Assert.isTrue(
			!this.sellingPriceDefined,
			"Class `" + this.modelClass + "` contains multiple methods marked with `@PriceForSale` annotation," +
				" which is not allowed!"
		);
		// only set if price configuration differs
		final Set<Currency> existingCurrencies = entityBuilder.getCurrencies();
		final Currency[] newCurrencies = Arrays.stream(sellingPriceAnnotation.allowedCurrencies())
			.map(Currency::getInstance)
			.filter(currency -> !existingCurrencies.contains(currency))
			.toArray(Currency[]::new);
		final boolean indexedPricePlacesDiffers = entityBuilder.getIndexedPricePlaces() != sellingPriceAnnotation.indexedPricePlaces();
		if (!entityBuilder.isWithPrice() || indexedPricePlacesDiffers || newCurrencies.length > 0) {
			// keep the scopes the price is already indexed in, exactly as `withPriceInCurrency` would
			final Set<Scope> priceIndexedInScopes = entityBuilder.getPriceIndexedInScopes();
			final Scope[] inScopes = priceIndexedInScopes.isEmpty() ?
				Scope.DEFAULT_SCOPES : priceIndexedInScopes.toArray(Scope.NO_SCOPE);
			if (newCurrencies.length > 0) {
				entityBuilder.withPriceInCurrencyIndexedInScope(
					sellingPriceAnnotation.indexedPricePlaces(), newCurrencies, inScopes
				);
			} else {
				// no new currency - an empty currency array would still emit a currency mutation that allows nothing
				entityBuilder.withPriceIndexedInScope(sellingPriceAnnotation.indexedPricePlaces(), inScopes);
			}
		}
		this.sellingPriceDefined = true;
	}

	/**
	 * Method defines that entity will have the associated data according to {@link AssociatedData} annotation. Method
	 * checks whether there are no duplicate definitions of the same associated data in single model class.
	 */
	private void defineAssociatedData(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull AssociatedData associatedDataAnnotation,
		@Nonnull String associatedDataName,
		@Nonnull String definer,
		@Nonnull Class<? extends Serializable> associatedDataType
	) {
		if (this.associatedDataDefined.containsKey(associatedDataName)) {
			throw new InvalidSchemaMutationException(
				"Entity model already defines associated data `" + associatedDataName + "` in `" + this.associatedDataDefined.get(
					associatedDataName) + "`!"
			);
		} else {
			this.associatedDataDefined.put(associatedDataName, definer);
		}
		final boolean supportedTypeOrItsArray = EvitaDataTypes.isSupportedTypeOrItsArray(associatedDataType);
		final boolean serializable = Serializable.class.isAssignableFrom(associatedDataType);

		if (!supportedTypeOrItsArray && !serializable) {
			throw new InvalidSchemaMutationException(
				"The type `" + associatedDataType + "` cannot be used for associated data `" + associatedDataName + "`. " +
					"It is not a directly supported evitaDB type and cannot be converted to a ComplexDataObject, because " +
					"it doesn't implement `Serializable` interface."
			);
		}

		entityBuilder.withAssociatedData(
			associatedDataName,
			supportedTypeOrItsArray ? associatedDataType : ComplexDataObject.class,
			whichIs -> {
				// description - only set if different
				if (!associatedDataAnnotation.description().isBlank() &&
					isStringNotEqual(whichIs.getDescription(), associatedDataAnnotation.description())
				) {
					whichIs.withDescription(associatedDataAnnotation.description());
				}
				// deprecation - only set if different
				if (!associatedDataAnnotation.deprecated().isBlank() &&
					isStringNotEqual(whichIs.getDeprecationNotice(), associatedDataAnnotation.deprecated())
				) {
					whichIs.deprecated(associatedDataAnnotation.deprecated());
				}
				// nullable - reconcile with annotation
				if (associatedDataAnnotation.nullable() && !whichIs.isNullable()) {
					whichIs.nullable();
				} else if (!associatedDataAnnotation.nullable() && whichIs.isNullable()) {
					whichIs.nullable(() -> false);
				}
				// localized - reconcile with annotation
				if (associatedDataAnnotation.localized() && !whichIs.isLocalized()) {
					whichIs.localized();
				} else if (!associatedDataAnnotation.localized() && whichIs.isLocalized()) {
					whichIs.localized(() -> false);
				}
				// searchable and its text expression - reconcile DEFAULT_SCOPE and the expression with annotation
				final Expression textExpression = parseTextExpression(associatedDataName, associatedDataAnnotation);
				if (associatedDataAnnotation.searchable()) {
					if (!whichIs.isSearchableInScope(Scope.DEFAULT_SCOPE) ||
						!Objects.equals(textExpression, whichIs.getTextExpression())) {
						if (textExpression == null) {
							whichIs.searchable();
						} else {
							whichIs.searchable(textExpression);
						}
					}
				} else if (whichIs.isSearchableInScope(Scope.DEFAULT_SCOPE)) {
					whichIs.nonSearchableInScope(Scope.DEFAULT_SCOPE);
				}
				// fulltext field settings - reconcile with annotation
				if (!associatedDataAnnotation.analyzer().equals(whichIs.getAnalyzer())) {
					whichIs.analyzer(associatedDataAnnotation.analyzer());
				}
				if (associatedDataAnnotation.lengthPivot() != whichIs.getLengthPivot()) {
					whichIs.lengthPivot(associatedDataAnnotation.lengthPivot());
				}
				final BigDecimal searchWeight = readAnnotationWeight(
					associatedDataAnnotation.searchWeight(), "Associated data `" + whichIs.getName() + "`"
				);
				if (searchWeight.compareTo(whichIs.getSearchWeight()) != 0) {
					whichIs.searchWeight(searchWeight);
				}
				// conflict resolution granularity override - reconcile with annotation. A defaulted (INHERITED)
				// annotation carries no opinion and must never overwrite an explicit override set through the
				// fluent builder, otherwise an idempotent re-derivation would silently reset it to INHERITED.
				if (associatedDataAnnotation.conflictResolution() != ConflictResolutionOverride.INHERITED &&
					associatedDataAnnotation.conflictResolution() != whichIs.getConflictResolutionOverride()) {
					whichIs.withConflictResolutionOverride(associatedDataAnnotation.conflictResolution());
				}
			}
		);
	}

	/**
	 * Parses the text expression of a searchable associated data annotation.
	 *
	 * @param associatedDataName       the name of the associated data, for the error message
	 * @param associatedDataAnnotation the annotation
	 * @return the parsed expression, or `null` when the annotation declares none
	 * @throws InvalidSchemaMutationException when the expression cannot be parsed
	 */
	@Nullable
	private static Expression parseTextExpression(
		@Nonnull String associatedDataName,
		@Nonnull AssociatedData associatedDataAnnotation
	) {
		final String textExpression = associatedDataAnnotation.textExpression();
		if (textExpression.isBlank()) {
			return null;
		}
		try {
			return ExpressionFactory.parse(textExpression);
		} catch (RuntimeException e) {
			throw new InvalidSchemaMutationException(
				"The text expression `" + textExpression + "` of associated data `" + associatedDataName +
					"` cannot be parsed: " + e.getMessage()
			);
		}
	}

	/**
	 * Method defines that entity will have the reference according to {@link Reference} annotation. Method checks
	 * whether there are no duplicate definitions of the same reference in single model class.
	 */
	private void defineReference(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull Reference reference,
		@Nonnull String referenceName,
		@Nonnull String definer,
		@Nonnull Class<?> referenceType
	) {
		checkDuplicateReference(referenceName, definer);

		final Cardinality cardinality = getCardinality(
			referenceType, reference.allowEmpty(), reference.allowDuplicates());
		final Class<?> examinedReferenceType = referenceType.isArray() ?
			referenceType.getComponentType() :
			referenceType;
		final TargetEntity targetEntity;
		final TargetEntity targetEntityGroup;

		final List<Entity> directEntity = this.reflectionLookup.getClassAnnotations(
			examinedReferenceType, Entity.class
		);
		if (directEntity.isEmpty()) {
			targetEntity = getTargetEntity(
				definer, ReferencedEntity.class, new TargetEntity(reference.entity(), reference.managed()),
				examinedReferenceType
			);
			targetEntityGroup = getTargetEntity(
				definer, ReferencedEntityGroup.class, new TargetEntity(
					reference.groupEntity(),
					reference.groupEntityManaged()
				), examinedReferenceType
			);
		} else {
			targetEntity = new TargetEntity(directEntity.get(0).name(), true);
			targetEntityGroup = new TargetEntity(reference.groupEntity(), reference.groupEntityManaged());
		}

		Assert.isTrue(
			!targetEntity.entityType().isBlank(),
			"Target entity type needs to be specified either by `@Reference` entity attribute or by `@ReferencedEntity` " +
				" and `@Entity` annotation on target class!"
		);

		final Map<String, String> relationAttributes = new HashMap<>(32);
		final Consumer<ReferenceSchemaBuilder> referenceBuilder = editor -> {
			// group type - only set if different
			if (!targetEntityGroup.entityType().isBlank()) {
				final String existingGroupType = editor.getReferencedGroupType();
				if (!targetEntityGroup.entityType().equals(existingGroupType)) {
					if (targetEntityGroup.managed()) {
						editor.withGroupTypeRelatedToEntity(targetEntityGroup.entityType());
					} else {
						editor.withGroupType(targetEntityGroup.entityType());
					}
				}
			}

			// description - only set if different
			if (!reference.description().isBlank() &&
				isStringNotEqual(editor.getDescription(), reference.description())
			) {
				editor.withDescription(reference.description());
			}
			// deprecation - only set if different
			if (!reference.deprecated().isBlank() &&
				isStringNotEqual(editor.getDeprecationNotice(), reference.deprecated())
			) {
				editor.deprecated(reference.deprecated());
			}

			applyReferenceScopedProperties(editor, reference);

			// conflict resolution granularity override - reconcile with annotation (reflected references are
			// read projections and deliberately never receive an override). A defaulted (INHERITED) annotation
			// carries no opinion and must never overwrite an explicit override set through the fluent builder,
			// otherwise an idempotent re-derivation would silently reset it back to INHERITED.
			if (reference.conflictResolution() != ConflictResolutionOverride.INHERITED &&
				reference.conflictResolution() != editor.getConflictResolutionOverride()) {
				editor.withConflictResolutionOverride(reference.conflictResolution());
			}

			defineReferenceAttributes(referenceType, editor, examinedReferenceType, relationAttributes);
		};

		Assert.isTrue(
			reference.managed() == targetEntity.managed(),
			"@Reference annotation managed flag needs to be consistent with @ReferencedEntity / @Entity annotations! " +
				"Managed flag is set to `" + reference.managed() + "` on target entity, " +
				"but `" + targetEntity.managed() + "` on reference definition in `" + definer + "`."
		);

		withdrawSearchableThroughBeforeRetarget(entityBuilder, reference, referenceName, targetEntity);
		if (targetEntity.managed()) {
			entityBuilder.withReferenceToEntity(
				referenceName, targetEntity.entityType(), cardinality,
				referenceBuilder
			);
		} else {
			entityBuilder.withReferenceTo(
				referenceName, targetEntity.entityType(), cardinality,
				referenceBuilder
			);
		}
	}

	/**
	 * Withdraws, in an edit of its own, the text composition modes the annotation drops from a reference whose target
	 * entity type it changes. The reference builder emits the target change before the annotation callback runs, so
	 * withdrawing the modes inside the callback comes too late: the target change is refused while a composition it
	 * invalidates is still declared.
	 *
	 * @param entityBuilder builder of the entity owning the reference
	 * @param reference     annotation describing the desired reference
	 * @param referenceName name of the reference
	 * @param targetEntity  target entity type, and whether it is managed, the annotation declares
	 */
	private static void withdrawSearchableThroughBeforeRetarget(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull Reference reference,
		@Nonnull String referenceName,
		@Nonnull TargetEntity targetEntity
	) {
		final ReferenceSchemaContract existing = entityBuilder.getReference(referenceName).orElse(null);
		if (existing == null || existing instanceof ReflectedReferenceSchemaContract ||
			existing.getSearchableThroughInScopes().isEmpty() ||
			(existing.isReferencedEntityTypeManaged() == targetEntity.managed() &&
				existing.getReferencedEntityType().equals(targetEntity.entityType()))) {
			return;
		}
		final Map<Scope, ReferenceSearchMode> desired = collectSearchableThroughModes(
			referenceName, reference.searchableThrough(), reference.scope()
		);
		if (!desired.keySet().containsAll(existing.getSearchableThroughInScopes().keySet())) {
			final Consumer<ReferenceSchemaBuilder> withdrawal =
				editor -> withdrawSearchableThroughModes(editor, desired);
			if (existing.isReferencedEntityTypeManaged()) {
				entityBuilder.withReferenceToEntity(
					referenceName, existing.getReferencedEntityType(), existing.getCardinality(), withdrawal
				);
			} else {
				entityBuilder.withReferenceTo(
					referenceName, existing.getReferencedEntityType(), existing.getCardinality(), withdrawal
				);
			}
		}
	}

	/**
	 * Method defines that entity will have the reference according to {@link Reference} annotation. Method checks
	 * whether there are no duplicate definitions of the same reference in single model class.
	 */
	private void defineReference(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull ReferenceSchemaContract reference,
		@Nonnull Class<?> referenceType
	) {
		final Class<?> examinedReferenceType = referenceType.isArray() ?
			referenceType.getComponentType() :
			referenceType;

		final Map<String, String> relationAttributes = new HashMap<>(32);
		final Consumer<ReferenceSchemaBuilder> referenceBuilder = editor ->
			defineReferenceAttributes(referenceType, editor, examinedReferenceType, relationAttributes);

		if (reference.isReferencedEntityTypeManaged()) {
			entityBuilder.withReferenceToEntity(
				reference.getName(),
				reference.getReferencedEntityType(),
				reference.getCardinality(),
				referenceBuilder
			);
		} else {
			entityBuilder.withReferenceTo(
				reference.getName(),
				reference.getReferencedEntityType(),
				reference.getCardinality(),
				referenceBuilder
			);
		}
	}

	/**
	 * Analyzes reference type members for attribute annotations.
	 * Unifies the processing of methods, fields, and record components using the MemberAccessor abstraction.
	 *
	 * @param referenceType             the class type being analyzed
	 * @param relationAttributesDefined map tracking already defined attributes to detect duplicates
	 * @param editor                    the reference schema editor
	 * @throws InvalidSchemaMutationException when an annotated attribute definition is invalid
	 */
	private void analyzeReferenceMembers(
		@Nonnull Class<?> referenceType,
		@Nonnull Map<String, String> relationAttributesDefined,
		@Nonnull ReferenceSchemaEditor<?> editor
	) {
		getAllMemberAccessors(referenceType)
			.forEach(member -> {
				final Attribute attributeAnnotation = member.getAnnotation(Attribute.class);
				if (attributeAnnotation != null) {
					final String attributeName = getNameOrElse(attributeAnnotation.name(), member::getName);
					final Class<?> memberType = verifyAttributeType(attributeName, member.getType(referenceType));
					@SuppressWarnings("unchecked") final Class<? extends Serializable> attributeType = (Class<? extends Serializable>) memberType;
					final Serializable defaultValue = member.getDefaultValue(referenceType);
					defineAttribute(
						null, editor, attributeAnnotation, attributeName,
						member.getDefiner(), attributeType, defaultValue, relationAttributesDefined
					);
				}
			});
	}

	/**
	 * Collects referenced attributes from all members of the reference type.
	 * Unifies the processing of methods, fields, and record components using the MemberAccessor abstraction.
	 *
	 * @param referenceType        the class type to collect attributes from
	 * @param referencedAttributes the set to add collected attribute names to
	 * @param attributeFilter      predicate to filter which attributes to include
	 */
	private void collectReferencedAttributesFromMembers(
		@Nonnull Class<?> referenceType,
		@Nonnull Set<String> referencedAttributes,
		@Nonnull Predicate<String> attributeFilter
	) {
		getAllMemberAccessors(referenceType)
			.forEach(member -> {
				final AttributeRef attributeAnnotation = member.getAnnotation(AttributeRef.class);
				if (attributeAnnotation != null) {
					final String attributeName = attributeAnnotation.value().isBlank() ?
						member.getName() : attributeAnnotation.value();
					if (attributeFilter.test(attributeName)) {
						referencedAttributes.add(attributeName);
					}
				}
			});
	}

	/**
	 * Defines reference attributes for a given reference type by analyzing the specified class,
	 * its methods, fields, or record components based on the provided schema builder and relation attributes.
	 * This method supports both entity and non-entity reference types (e.g., relation mapping DTOs).
	 *
	 * @param referenceType         the class type of the reference for which the attributes are defined
	 * @param editor                the schema builder used for defining and modifying the schema for reference attributes
	 * @param examinedReferenceType the class type being analyzed for control annotations and attributes
	 * @param relationAttributes    a map of relationship attributes that define the linking details for the reference
	 */
	private void defineReferenceAttributes(
		@Nonnull Class<?> referenceType,
		@Nonnull ReferenceSchemaBuilder editor,
		@Nonnull Class<?> examinedReferenceType,
		@Nonnull Map<String, String> relationAttributes
	) {
		// we need also to analyze the target type for presence of control annotations in case the type is not
		// entity itself (i.e. is a relation mapping DTO)
		if (this.reflectionLookup.getClassAnnotations(examinedReferenceType, Entity.class).isEmpty()) {
			analyzeReferenceMembers(examinedReferenceType, relationAttributes, editor);
			defineSortableAttributeCompounds(referenceType, editor);
		}
	}

	/**
	 * Method defines that entity will have the reference according to {@link ReflectedReference} annotation. Method
	 * checks whether there are no duplicate definitions of the same reference in single model class.
	 */
	private void defineReflectedReference(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull ReflectedReference reference,
		@Nonnull String referenceName,
		@Nonnull String definer,
		@Nonnull Class<?> referenceType
	) {
		checkDuplicateReference(referenceName, definer);

		final Class<?> examinedReferenceType = referenceType.isArray() ?
			referenceType.getComponentType() :
			referenceType;
		final TargetEntity targetEntity;

		final List<Entity> directEntity = this.reflectionLookup.getClassAnnotations(
			examinedReferenceType, Entity.class
		);
		if (directEntity.isEmpty()) {
			targetEntity = getTargetEntity(
				definer, ReferencedEntity.class,
				new TargetEntity(reference.ofEntity(), true),
				examinedReferenceType
			);
		} else {
			targetEntity = new TargetEntity(directEntity.get(0).name(), true);
		}

		Assert.isTrue(
			!targetEntity.entityType().isBlank(),
			"Target entity of reference `" + referenceName + "` type needs to be specified either by " +
				"`@ReflectedReference` entity attribute or by `@ReferencedEntity` and `@Entity` annotation on target class!"
		);

		final Map<String, String> relationAttributes = new HashMap<>(32);
		final Consumer<ReflectedReferenceSchemaBuilder> reflectedReferenceBuilder = editor -> {

			// set cardinality first - only if different
			if (reference.allowEmpty() != InheritableBoolean.INHERITED) {
				final Cardinality newCardinality = getCardinality(
					referenceType,
					reference.allowEmpty() == InheritableBoolean.TRUE,
					false
				);
				if (editor.isCardinalityInherited() || editor.getCardinality() != newCardinality) {
					editor.withCardinality(newCardinality);
				}
			}

			// description - only set if different
			if (
				!reference.description().isBlank() && (
					editor.isDescriptionInherited() ||
						isStringNotEqual(editor.getDescription(), reference.description())
				)
			) {
				editor.withDescription(reference.description());
			}
			// deprecation - only set if different
			if (
				!reference.deprecated().isBlank() && (
					editor.isDeprecatedInherited() ||
						isStringNotEqual(editor.getDeprecationNotice(), reference.deprecated())
				)
			) {
				editor.deprecated(reference.deprecated());
			}

			applyReflectedReferenceScopedProperties(editor, reference);

			final Set<String> referencedAttributes = CollectionUtils.createHashSet(32);
			// we need also to analyze the target type for presence of control annotations in case the type is not
			// entity itself (i.e. is a relation mapping DTO)
			if (this.reflectionLookup.getClassAnnotations(examinedReferenceType, Entity.class).isEmpty()) {
				// analyze reference members for attributes
				analyzeReferenceMembers(examinedReferenceType, relationAttributes, editor);

				// collect referenced attributes if inheritance behavior requires it
				if (reference.attributesInheritanceBehavior() == AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED) {
					final Set<String> allowedAttributeNames = new HashSet<>(
						Arrays.asList(reference.attributeInheritanceFilter()));
					final Predicate<String> attributeFilter = attributeName -> !allowedAttributeNames.contains(
						attributeName);
					collectReferencedAttributesFromMembers(
						examinedReferenceType, referencedAttributes, attributeFilter
					);
				}
			}

			switch (reference.attributesInheritanceBehavior()) {
				case INHERIT_ONLY_SPECIFIED -> {
					// merge specified and collected attributes
					final String[] attributeNames = Stream.concat(
						Arrays.stream(reference.attributeInheritanceFilter()),
						referencedAttributes.stream()
					).toArray(String[]::new);
					// only set if inheritance behavior or filter differs
					if (
						editor.getAttributesInheritanceBehavior() != AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED ||
							!Arrays.equals(editor.getAttributeInheritanceFilter(), attributeNames)
					) {
						editor.withAttributesInherited(attributeNames);
					}
				}
				case INHERIT_ALL_EXCEPT -> {
					// only set if inheritance behavior or filter differs
					if (editor.getAttributesInheritanceBehavior() != AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT) {
						editor.withAttributesInheritedExcept(
							reference.attributeInheritanceFilter()
						);
					}
				}
			}

			defineSortableAttributeCompounds(referenceType, editor);
		};

		entityBuilder.withReflectedReferenceToEntity(
			referenceName, targetEntity.entityType(), reference.ofName(), reflectedReferenceBuilder
		);
	}

	/**
	 * Method defines that entity will have the reflected reference based on an existing
	 * {@link ReflectedReferenceSchemaContract}. This is used when a reference is already defined
	 * (e.g., from @ReferenceRef annotation) and needs to be enhanced with attributes from the
	 * referenced type's members.
	 *
	 * @param entityBuilder the entity schema builder to add the reference to
	 * @param reference     the existing reflected reference schema contract
	 * @param referenceType the class type of the reference for analyzing attributes
	 */
	private void defineReflectedReference(
		@Nonnull EntitySchemaBuilder entityBuilder,
		@Nonnull ReflectedReferenceSchemaContract reference,
		@Nonnull Class<?> referenceType
	) {
		final Class<?> examinedReferenceType = referenceType.isArray() ?
			referenceType.getComponentType() :
			referenceType;

		final Map<String, String> relationAttributes = new HashMap<>(32);
		final Consumer<ReflectedReferenceSchemaBuilder> reflectedReferenceBuilder = editor -> {
			// we need also to analyze the target type for presence of control annotations in case the type is not
			// entity itself (i.e. is a relation mapping DTO)
			if (this.reflectionLookup.getClassAnnotations(examinedReferenceType, Entity.class).isEmpty()) {
				analyzeReferenceMembers(examinedReferenceType, relationAttributes, editor);
				defineSortableAttributeCompounds(referenceType, editor);
			}
		};

		entityBuilder.withReflectedReferenceToEntity(
			reference.getName(),
			reference.getReferencedEntityType(),
			reference.getReflectedReferenceName(),
			reflectedReferenceBuilder
		);
	}

	/**
	 * Defines sortable attribute compounds for a given type using the provided schema editor.
	 * This method collects all annotations of type {@link SortableAttributeCompounds} or
	 * {@link SortableAttributeCompound} present on the specified class and processes them to
	 * configure sortable attribute compounds within the provided editor.
	 *
	 * @param type   the class type whose annotations are to be processed; must not be null
	 * @param editor the schema editor responsible for handling sortable attribute compounds; must not be null
	 */
	private void defineSortableAttributeCompounds(
		@Nonnull Class<?> type,
		@Nonnull SortableAttributeCompoundSchemaProviderEditor<?, ?, ?> editor
	) {
		// Note: getClassAnnotations already handles repeatable annotations by extracting
		// individual @SortableAttributeCompound annotations from @SortableAttributeCompounds container
		this.reflectionLookup.getClassAnnotations(type, SortableAttributeCompound.class)
			.forEach(sortableAttributeCompound -> {
				final String compoundName = sortableAttributeCompound.name();
				final List<AttributeElement> newElements = Arrays.stream(sortableAttributeCompound.attributeElements())
					.map(it -> new AttributeElement(it.attributeName(), it.orderDirection(), it.orderBehaviour()))
					.toList();

				// check if compound already exists with same configuration
				final Optional<? extends SortableAttributeCompoundSchemaContract> existingCompound =
					editor.getSortableAttributeCompound(compoundName);

				if (existingCompound.isPresent()) {
					final SortableAttributeCompoundSchemaContract existing = existingCompound.get();
					// check if all properties match
					final boolean elementsMatch = existing.getAttributeElements().equals(newElements);
					final boolean descriptionMatch = !isStringNotEqual(
						existing.getDescription(), sortableAttributeCompound.description());
					final boolean deprecationMatch = !isStringNotEqual(
						existing.getDeprecationNotice(), sortableAttributeCompound.deprecated());
					final Set<Scope> existingScopes = existing.getIndexedInScopes();
					final Set<Scope> newScopes = sortableAttributeCompound.scope().length == 0
						? Collections.emptySet()
						: Set.of(sortableAttributeCompound.scope());
					final boolean scopesMatch = existingScopes.equals(newScopes);

					// if everything matches, skip creating mutation
					if (elementsMatch && descriptionMatch && deprecationMatch && scopesMatch) {
						return;
					}
				}

				// only call builder if compound doesn't exist or has different configuration
				editor.withSortableAttributeCompound(
					compoundName,
					newElements.toArray(AttributeElement[]::new),
					whichIs -> {
						// description - only set if different
						if (isStringNotEqual(whichIs.getDescription(), sortableAttributeCompound.description())) {
							whichIs.withDescription(sortableAttributeCompound.description());
						}
						// deprecation - only change if different
						if (sortableAttributeCompound.deprecated().isBlank()) {
							if (whichIs.getDeprecationNotice() != null) {
								whichIs.notDeprecatedAnymore();
							}
						} else if (isStringNotEqual(
							whichIs.getDeprecationNotice(), sortableAttributeCompound.deprecated())) {
							whichIs.deprecated(sortableAttributeCompound.deprecated());
						}
						// indexed scopes - only set if different
						final Set<Scope> existingScopes = whichIs.getIndexedInScopes();
						if (sortableAttributeCompound.scope().length == 0) {
							if (!existingScopes.isEmpty()) {
								whichIs.nonIndexed();
							}
						} else {
							final Set<Scope> newScopes = Set.of(sortableAttributeCompound.scope());
							if (!existingScopes.equals(newScopes)) {
								whichIs.indexedInScope(sortableAttributeCompound.scope());
							}
						}
					}
				);
			});
	}

	/**
	 * Method identifies the referenced entity by referenced class contents and transforms that information into an
	 * enveloping DTO {@link TargetEntity}.
	 *
	 * @param caller              String representation of the place that contains the reference
	 * @param lookedUpAnnotation  annotation to analyze
	 * @param defaultTargetEntity default value if no other is found within this method
	 * @param referenceType       the referenced class to analyze
	 * @return fabricated {@link TargetEntity} or `defaultTargetEntity`
	 */
	@Nonnull
	private TargetEntity getTargetEntity(
		@Nonnull String caller,
		@Nonnull Class<? extends Annotation> lookedUpAnnotation,
		@Nonnull TargetEntity defaultTargetEntity,
		@Nonnull Class<?> referenceType
	) {
		final TargetEntity targetEntity;
		if (defaultTargetEntity.entityType().isBlank() && !EvitaDataTypes.isSupportedTypeOrItsArray(referenceType)) {
			final Class<?> targetType = referenceType.isArray() ? referenceType.getComponentType() : referenceType;
			if (targetType.isRecord()) {
				final List<RecordComponent> recordComponents = Arrays.stream(targetType.getRecordComponents())
					.filter(it -> it.getAnnotation(lookedUpAnnotation) != null)
					.toList();
				final List<RecordComponent> nonPrimaryKeyComponents = recordComponents
					.stream()
					.filter(it -> !EvitaDataTypes.isSupportedTypeOrItsArray(it.getType()))
					.toList();
				if (recordComponents.isEmpty()) {
					return defaultTargetEntity;
				} else if (nonPrimaryKeyComponents.size() == 1) {
					final RecordComponent recordComponent = nonPrimaryKeyComponents.get(0);
					final Class<?> targetEntityType = recordComponent.getType();
					targetEntity = getTargetEntity(targetEntityType, caller, lookedUpAnnotation, referenceType);
				} else if (recordComponents.size() == 1) {
					final RecordComponent recordComponent = recordComponents.get(0);
					final Class<?> targetEntityType = recordComponent.getType();
					if (int.class.isAssignableFrom(targetEntityType) || Integer.class.isAssignableFrom(
						targetEntityType)) {
						targetEntity = new TargetEntity(recordComponent.getName(), false);
					} else {
						throw new InvalidSchemaMutationException(
							"Record component `" + recordComponent + "` on class `" + referenceType + "` returns " +
								"a type that cannot be used for referenced entity!"
						);
					}
				} else {
					throw new InvalidSchemaMutationException(
						"Multiple (" + recordComponents.stream()
							.map(RecordComponent::toString)
							.collect(Collectors.joining(
								", ")) + ") record components have annotation `@" + lookedUpAnnotation.getSimpleName() + "` specified. " +
							"We need to select one in order to infer target entity type, but we don't know which one."
					);
				}
			} else {
				final List<Method> getters = this.reflectionLookup.findAllGettersHavingAnnotation(
					targetType, lookedUpAnnotation);
				final List<Method> nonPrimaryKeyGetters = getters
					.stream()
					.filter(it -> !EvitaDataTypes.isSupportedTypeOrItsArray(extractReturnType(this.modelClass, it)))
					.toList();
				if (getters.isEmpty()) {
					final Map<Field, ? extends List<? extends Annotation>> fields = this.reflectionLookup.getFields(
						targetType, lookedUpAnnotation);
					final Map<Field, ? extends List<? extends Annotation>> nonPrimaryKeyFields = fields
						.entrySet()
						.stream()
						.filter(it -> !EvitaDataTypes.isSupportedTypeOrItsArray(it.getKey().getType()))
						.collect(
							Collectors.toMap(
								Entry::getKey,
								Entry::getValue
							)
						);
					if (fields.isEmpty()) {
						return defaultTargetEntity;
					} else if (nonPrimaryKeyFields.size() == 1) {
						final Field field = nonPrimaryKeyFields.keySet().iterator().next();
						final Class<?> targetEntityType = field.getType();
						targetEntity = getTargetEntity(targetEntityType, caller, lookedUpAnnotation, referenceType);
					} else if (fields.size() == 1) {
						final Field field = fields.keySet().iterator().next();
						final Class<?> targetEntityType = field.getType();
						if (int.class.isAssignableFrom(targetEntityType) || Integer.class.isAssignableFrom(
							targetEntityType)) {
							targetEntity = new TargetEntity(field.getName(), false);
						} else {
							throw new InvalidSchemaMutationException(
								"Field `" + field.toGenericString() + "` on class `" + referenceType + "` returns " +
									"a type that cannot be used for referenced entity!"
							);
						}
					} else {
						throw new InvalidSchemaMutationException(
							"Multiple (" + fields.keySet().stream()
								.map(Field::toGenericString)
								.collect(Collectors.joining(
									", ")) + ") fields have annotation `@" + lookedUpAnnotation.getSimpleName() + "` specified. " +
								"We need to select one in order to infer target entity type, but we don't know which one."
						);
					}
				} else if (nonPrimaryKeyGetters.size() == 1 || nonPrimaryKeyGetters.stream().map(
					it -> extractReturnType(this.modelClass, it)).distinct().count() == 1L) {
					final Method getter = nonPrimaryKeyGetters.get(0);
					final Class<?> targetEntityType = extractReturnType(this.modelClass, getter);
					targetEntity = getTargetEntity(targetEntityType, caller, lookedUpAnnotation, referenceType);
				} else if (getters.size() == 1) {
					final Method getter = getters.get(0);
					final Class<?> targetEntityType = extractReturnType(this.modelClass, getter);
					if (int.class.isAssignableFrom(targetEntityType) || Integer.class.isAssignableFrom(
						targetEntityType)) {
						targetEntity = new TargetEntity(
							ReflectionLookup.getPropertyNameFromMethodName(getter.getName()), false
						);
					} else {
						throw new InvalidSchemaMutationException(
							"Method `" + getter.toGenericString() + "` on class `" + referenceType + "` returns " +
								"a type that cannot be used for referenced entity!"
						);
					}
				} else {
					throw new InvalidSchemaMutationException(
						"Multiple (" + getters.stream()
							.map(Method::toGenericString)
							.collect(Collectors.joining(
								", ")) + ") getters have annotation `@" + lookedUpAnnotation.getSimpleName() + "` specified and have different cardinality. " +
							"We need to select one in order to infer target entity type, but we don't know which one."
					);
				}
			}
		} else {
			targetEntity = defaultTargetEntity;
		}

		return targetEntity;
	}

	/**
	 * Retrieves entity information from {@link Entity} attribute placed on referenced entity type.
	 *
	 * @param targetEntityType   the class to introspect for {@link Entity} annotation
	 * @param caller             for the sake of error message
	 * @param lookedUpAnnotation for the sake of error message
	 * @param referenceType      for the sake of error message
	 * @return fabricated {@link TargetEntity}
	 */
	@Nonnull
	private TargetEntity getTargetEntity(
		@Nonnull Class<?> targetEntityType,
		@Nonnull String caller,
		@Nonnull Class<? extends Annotation> lookedUpAnnotation,
		@Nonnull Class<?> referenceType
	) {
		final TargetEntity targetEntity;
		final List<Entity> targetEntityAnnotations = this.reflectionLookup.getClassAnnotations(
			targetEntityType, Entity.class
		);
		if (targetEntityAnnotations.isEmpty()) {
			throw new InvalidSchemaMutationException(
				"There is no `@Entity` annotation available on class `" + targetEntityType + "` referenced " +
					"by `@" + lookedUpAnnotation.getSimpleName() + "` in class `" + referenceType + "` and no " +
					"entity is defined on annotated method `" + caller + "`!"
			);
		} else {
			final Entity targetEntityAnnotation = targetEntityAnnotations.get(0);
			final String targetEntityName = getNameOrElse(
				targetEntityAnnotation.name(),
				targetEntityType::getSimpleName
			);
			targetEntity = new TargetEntity(targetEntityName, true);
		}
		return targetEntity;
	}

	/**
	 * Creates MemberAccessor instances for all getters in the target class.
	 *
	 * @param targetClass the class to extract getters from
	 * @return stream of MemberAccessor instances for each getter
	 */
	@Nonnull
	private Stream<MemberAccessor> getMethodAccessors(@Nonnull Class<?> targetClass) {
		return this.reflectionLookup.findAllGetters(targetClass).stream()
			.map(it -> new MethodMemberAccessor(it, this.reflectionLookup));
	}

	/**
	 * Creates MemberAccessor instances for all annotated fields in the target class.
	 *
	 * @param targetClass the class to extract fields from
	 * @return stream of MemberAccessor instances for each annotated field
	 */
	@Nonnull
	private Stream<MemberAccessor> getFieldAccessors(@Nonnull Class<?> targetClass) {
		return this.reflectionLookup.getFields(targetClass).entrySet().stream()
			.map(entry -> new FieldMemberAccessor(entry.getKey(), entry.getValue()));
	}

	/**
	 * Creates MemberAccessor instances for all members based on class type.
	 * For records, returns record components. For regular classes, returns fields and methods.
	 *
	 * @param targetClass the class to extract members from
	 * @return stream of MemberAccessor instances for all relevant members
	 */
	@Nonnull
	private Stream<MemberAccessor> getAllMemberAccessors(@Nonnull Class<?> targetClass) {
		if (targetClass.isRecord()) {
			return getRecordComponentAccessors(targetClass);
		} else {
			return Stream.concat(
				getFieldAccessors(targetClass),
				getMethodAccessors(targetClass)
			);
		}
	}

	/**
	 * Unified accessor for class members (methods, fields, record components).
	 * Provides consistent access to annotations, names, types, and default values,
	 * enabling unified processing of different member types.
	 */
	private interface MemberAccessor {

		/**
		 * Returns the annotation of the specified type, or null if not present.
		 *
		 * @param annotationType the annotation class to look for
		 * @param <A>            the annotation type
		 * @return the annotation instance or null
		 */
		@Nullable
		<A extends Annotation> A getAnnotation(@Nonnull Class<A> annotationType);

		/**
		 * Returns the property name derived from this member.
		 *
		 * @return the property name
		 */
		@Nonnull
		String getName();

		/**
		 * Returns the resolved type of this member (unwrapping Optional, Collection, etc.).
		 *
		 * @param modelClass the model class context for type resolution
		 * @return the resolved type
		 */
		@Nonnull
		Class<?> getType(@Nonnull Class<?> modelClass);

		/**
		 * Returns the default value if available, null otherwise.
		 *
		 * @param modelClass the model class context for default value extraction
		 * @return the default value or null
		 */
		@Nullable
		Serializable getDefaultValue(@Nonnull Class<?> modelClass);

		/**
		 * Returns a string representation for error messages.
		 *
		 * @return string identifying this member
		 */
		@Nonnull
		String getDefiner();

		/**
		 * Checks if this member has any annotation whose type is present in the given set.
		 *
		 * @param annotationTypes set of annotation types to check for
		 * @return true if member has at least one annotation from the set
		 */
		boolean hasAnyOf(@Nonnull Set<Class<? extends Annotation>> annotationTypes);

	}

	/**
	 * DTO for passing information about the referenced entity.
	 *
	 * @param entityType name of the entity
	 * @param managed    true if the entity is expected to be managed by Evita
	 */
	private record TargetEntity(@Nonnull String entityType, boolean managed) {
	}

	/**
	 * Record contains the analysis result.
	 */
	public record AnalysisResult(
		@Nonnull String entityType,
		@Nonnull LocalCatalogSchemaMutation[] catalogMutations,
		@Nonnull LocalCatalogSchemaMutation[] entityMutations
	) {
		private final static LocalCatalogSchemaMutation[] EMPTY_MUTATIONS = new LocalCatalogSchemaMutation[0];

		public AnalysisResult(@Nonnull String entityType) {
			this(entityType, EMPTY_MUTATIONS, EMPTY_MUTATIONS);
		}


		@Nonnull
		public LocalCatalogSchemaMutation[] mutations() {
			return ArrayUtils.mergeArrays(this.catalogMutations, this.entityMutations);
		}
	}

	/**
	 * MemberAccessor implementation for class fields.
	 * Extracts annotations from the provided annotation list, uses field name directly,
	 * and extracts default values by instantiating the class with default constructor.
	 */
	private record FieldMemberAccessor(
		@Nonnull Field field,
		@Nonnull List<Annotation> annotations
	) implements MemberAccessor {

		@Override
		@Nullable
		@SuppressWarnings("unchecked")
		public <A extends Annotation> A getAnnotation(@Nonnull Class<A> annotationType) {
			return (A) this.annotations.stream()
				.filter(annotationType::isInstance)
				.findFirst()
				.orElse(null);
		}

		@Override
		@Nonnull
		public String getName() {
			return this.field.getName();
		}

		@Override
		@Nonnull
		public Class<?> getType(@Nonnull Class<?> modelClass) {
			return extractFieldType(modelClass, this.field);
		}

		@Override
		@Nullable
		public Serializable getDefaultValue(@Nonnull Class<?> modelClass) {
			return extractValueFromField(modelClass, this.field);
		}

		@Override
		@Nonnull
		public String getDefiner() {
			return this.field.toGenericString();
		}

		@Override
		public boolean hasAnyOf(@Nonnull Set<Class<? extends Annotation>> annotationTypes) {
			for (Annotation annotation : this.annotations) {
				if (annotationTypes.contains(annotation.annotationType())) {
					return true;
				}
			}
			return false;
		}

	}

	/**
	 * MemberAccessor implementation for record components.
	 * Extracts annotations directly from the component, uses component name,
	 * and returns null for default values (records don't support default values).
	 */
	private record RecordComponentMemberAccessor(
		@Nonnull RecordComponent recordComponent
	) implements MemberAccessor {

		@Override
		@Nullable
		public <A extends Annotation> A getAnnotation(@Nonnull Class<A> annotationType) {
			return this.recordComponent.getAnnotation(annotationType);
		}

		@Override
		@Nonnull
		public String getName() {
			return this.recordComponent.getName();
		}

		@Override
		@Nonnull
		public Class<?> getType(@Nonnull Class<?> modelClass) {
			return extractRecordComponentType(modelClass, this.recordComponent);
		}

		@Override
		@Nullable
		public Serializable getDefaultValue(@Nonnull Class<?> modelClass) {
			// Record components don't have default values
			return null;
		}

		@Override
		@Nonnull
		public String getDefiner() {
			return this.recordComponent.toString();
		}

		@Override
		public boolean hasAnyOf(@Nonnull Set<Class<? extends Annotation>> annotationTypes) {
			for (Annotation annotation : this.recordComponent.getAnnotations()) {
				if (annotationTypes.contains(annotation.annotationType())) {
					return true;
				}
			}
			return false;
		}

	}

	/**
	 * MemberAccessor implementation for getter methods.
	 * Extracts annotations via ReflectionLookup, property names from method names,
	 * types from return types, and default values from default method implementations.
	 */
	private record MethodMemberAccessor(
		@Nonnull Method method,
		@Nonnull ReflectionLookup reflectionLookup
	) implements MemberAccessor {

		@Override
		@Nullable
		public <A extends Annotation> A getAnnotation(@Nonnull Class<A> annotationType) {
			return this.reflectionLookup.getAnnotationInstance(this.method, annotationType);
		}

		@Override
		@Nonnull
		public String getName() {
			return ReflectionLookup.getPropertyNameFromMethodName(this.method.getName());
		}

		@Override
		@Nonnull
		public Class<?> getType(@Nonnull Class<?> modelClass) {
			return extractReturnType(modelClass, this.method);
		}

		@Override
		@Nullable
		public Serializable getDefaultValue(@Nonnull Class<?> modelClass) {
			return this.method.isDefault()
				? ClassSchemaAnalyzer.extractDefaultValue(modelClass, this.method)
				: null;
		}

		@Override
		@Nonnull
		public String getDefiner() {
			return this.method.toGenericString();
		}

		@Override
		public boolean hasAnyOf(@Nonnull Set<Class<? extends Annotation>> annotationTypes) {
			for (Annotation annotation : this.method.getAnnotations()) {
				if (annotationTypes.contains(annotation.annotationType())) {
					return true;
				}
			}
			return false;
		}

	}

}
