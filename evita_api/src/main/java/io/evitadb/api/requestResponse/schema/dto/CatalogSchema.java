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

package io.evitadb.api.requestResponse.schema.dto;

import io.evitadb.api.EvitaContract;
import io.evitadb.api.exception.CatalogAlreadyPresentException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.FulltextAnalyzerSchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextLanguageSchemaContract;
import io.evitadb.api.requestResponse.schema.FulltextResourceSchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedGlobalAttributeUniquenessType;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.NamingConvention;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.schema.dto.EntitySchema._internalGenerateNameVariantIndex;
import static java.util.Optional.ofNullable;

/**
 * Catalog schema contains structural information about one Evita catalog. It maintains the collection of globally
 * unique attributes shared among multiple {@link EntitySchemaContract}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 * @see io.evitadb.api.CatalogContract
 */
@Immutable
@ThreadSafe
@EqualsAndHashCode(of = {"version", "name"})
public final class CatalogSchema implements CatalogSchemaContract {
	@Serial private static final long serialVersionUID = -1582409928666780010L;

	private final int version;
	@Getter @Nonnull private final String name;
	@Getter private final Map<NamingConvention, String> nameVariants;
	@Getter @Nullable private final String description;
	/**
	 * Catalog-level transaction conflict resolution override, or `null` when the catalog inherits the engine-level
	 * default declared on {@link io.evitadb.api.configuration.TransactionOptions}. The field is deliberately stored as
	 * a bare nullable reference and exposed as an {@link Optional} through {@link #getConflictResolution()}.
	 */
	@Nullable private final ConflictResolution conflictResolution;
	@Getter @Nonnull private final Set<CatalogEvolutionMode> catalogEvolutionMode;
	@Nonnull private final Map<String, GlobalAttributeSchema> attributes;
	/**
	 * Index of attribute names that allows to quickly lookup attribute schemas by attribute name in specific naming
	 * convention. Key is the name in specific name convention, value is array of size {@link NamingConvention#values()}
	 * where reference to {@link AttributeSchemaContract} is placed on index of naming convention that matches the key.
	 */
	private final Map<String, GlobalAttributeSchema[]> attributeNameIndex;
	/**
	 * Word splitting declared per language for fulltext, keyed by ISO 639 language code.
	 */
	@Nonnull private final Map<String, FulltextLanguageSchemaContract> fulltextLanguages;
	/**
	 * Named fulltext resources (lists analysis steps read by name), keyed by name.
	 */
	@Nonnull private final Map<String, FulltextResourceSchemaContract> fulltextResources;
	/**
	 * Named fulltext analyzers declared in the catalog, keyed by name.
	 */
	@Nonnull private final Map<String, FulltextAnalyzerSchemaContract> fulltextAnalyzers;
	/**
	 * Function allows accessing actual entity schemas of catalog entity collections.
	 */
	@Getter
	@Nonnull
	private final EntitySchemaProvider entitySchemaAccessor;

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of CatalogSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 */
	public static CatalogSchema _internalBuild(
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable ConflictResolution conflictResolution,
		@Nonnull Set<CatalogEvolutionMode> evolutionMode,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return new CatalogSchema(
			1, name, nameVariants, null, conflictResolution, evolutionMode,
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			Collections.emptyMap(),
			entitySchemaAccessor
		);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of CatalogSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 */
	public static CatalogSchema _internalBuild(
		int version,
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable ConflictResolution conflictResolution,
		@Nonnull Set<CatalogEvolutionMode> evolutionMode,
		@Nonnull Map<String, GlobalAttributeSchemaContract> attributes,
		@Nonnull Map<String, FulltextLanguageSchemaContract> fulltextLanguages,
		@Nonnull Map<String, FulltextResourceSchemaContract> fulltextResources,
		@Nonnull Map<String, FulltextAnalyzerSchemaContract> fulltextAnalyzers,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return new CatalogSchema(
			version, name, nameVariants, description, conflictResolution, evolutionMode,
			attributes,
			fulltextLanguages,
			fulltextResources,
			fulltextAnalyzers,
			entitySchemaAccessor
		);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of CatalogSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 */
	@Nonnull
	public static CatalogSchema _internalBuild(
		@Nonnull CatalogSchemaContract baseSchema
	) {
		return baseSchema instanceof CatalogSchema catalogSchema ?
			catalogSchema :
			new CatalogSchema(
				baseSchema.version(),
				baseSchema.getName(),
				baseSchema.getNameVariants(),
				baseSchema.getDescription(),
				baseSchema.getConflictResolution().orElse(null),
				baseSchema.getCatalogEvolutionMode(),
				baseSchema.getAttributes(),
				baseSchema.getFulltextLanguages(),
				baseSchema.getFulltextResources(),
				baseSchema.getFulltextAnalyzers(),
				new EntitySchemaProvider() {
					@Nonnull
					@Override
					public Collection<EntitySchemaContract> getEntitySchemas() {
						return baseSchema.getEntitySchemas();
					}

					@Nonnull
					@Override
					public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
						return baseSchema.getEntitySchema(entityType)
							.map(schema -> ((EntitySchemaDecorator) schema).getDelegate());
					}
				}
			);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of CatalogSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 */
	@Nonnull
	public static CatalogSchema _internalBuildWithUpdatedVersion(
		@Nonnull CatalogSchemaContract baseSchema,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return new CatalogSchema(
				baseSchema.version() + 1,
				baseSchema.getName(),
				baseSchema.getNameVariants(),
				baseSchema.getDescription(),
				baseSchema.getConflictResolution().orElse(null),
				baseSchema.getCatalogEvolutionMode(),
				baseSchema.getAttributes(),
				baseSchema.getFulltextLanguages(),
				baseSchema.getFulltextResources(),
				baseSchema.getFulltextAnalyzers(),
				entitySchemaAccessor
			);
	}

	/**
	 * This method is for internal purposes only. It could be used for reconstruction of CatalogSchema from
	 * different package than current, but still internal code of the Evita ecosystems.
	 *
	 * Do not use this method from in the client code!
	 */
	@Nonnull
	public static CatalogSchema _internalBuildWithUpdatedEntitySchemaAccessor(
		@Nonnull CatalogSchemaContract baseSchema,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return new CatalogSchema(
			baseSchema.version(),
			baseSchema.getName(),
			baseSchema.getNameVariants(),
			baseSchema.getDescription(),
			baseSchema.getConflictResolution().orElse(null),
			baseSchema.getCatalogEvolutionMode(),
			baseSchema.getAttributes(),
			baseSchema.getFulltextLanguages(),
			baseSchema.getFulltextResources(),
			baseSchema.getFulltextAnalyzers(),
			entitySchemaAccessor
		);
	}

	/**
	 * This method is for internal purposes only. It builds the next version of the catalog schema that differs from
	 * the base schema only in its fulltext languages, resources and analyzers - what the fulltext schema mutations
	 * change.
	 *
	 * Do not use this method from in the client code!
	 *
	 * @param baseSchema           the schema to derive the next version from
	 * @param fulltextLanguages    the word splitting per language of the new version, keyed by ISO 639 code
	 * @param fulltextResources    the fulltext resources of the new version, keyed by name
	 * @param fulltextAnalyzers    the fulltext analyzers of the new version, keyed by name
	 * @param entitySchemaAccessor the accessor of the entity schemas
	 * @return the next version of the schema
	 */
	@Nonnull
	public static CatalogSchema _internalBuildWithFulltext(
		@Nonnull CatalogSchemaContract baseSchema,
		@Nonnull Map<String, FulltextLanguageSchemaContract> fulltextLanguages,
		@Nonnull Map<String, FulltextResourceSchemaContract> fulltextResources,
		@Nonnull Map<String, FulltextAnalyzerSchemaContract> fulltextAnalyzers,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		return new CatalogSchema(
			baseSchema.version() + 1,
			baseSchema.getName(),
			baseSchema.getNameVariants(),
			baseSchema.getDescription(),
			baseSchema.getConflictResolution().orElse(null),
			baseSchema.getCatalogEvolutionMode(),
			baseSchema.getAttributes(),
			fulltextLanguages,
			fulltextResources,
			fulltextAnalyzers,
			entitySchemaAccessor
		);
	}

	/**
	 * Checks if the given catalog name is available for use by verifying its uniqueness
	 * against the existing catalog names in the system. If a conflict is detected, a
	 * {@link CatalogAlreadyPresentException} is thrown.
	 *
	 * @param evita the Evita contract instance containing information about the existing catalogs
	 * @param catalogName the name of the catalog to check for availability
	 * @throws CatalogAlreadyPresentException if a catalog with a conflicting name is already present
	 */
	public static void checkCatalogNameIsAvailable(@Nonnull EvitaContract evita, @Nonnull String catalogName) {
		checkCatalogNameIsAvailable(evita, catalogName, null);
	}

	/**
	 * Checks if the given catalog name is available for use by verifying its uniqueness against the existing
	 * catalog names in the system, disregarding one catalog that the same operation removes.
	 *
	 * The exclusion exists for operations that *move* a catalog rather than add one. A rename and a replace both
	 * take a name away in the very act of introducing one, so measuring the new name against a set that still
	 * holds the departing name asks whether the catalog collides with itself - and answers yes for every pair of
	 * names that differ only in naming convention. Renaming `myCatalog` to `my_catalog` is the shortest example:
	 * legitimate, since the set that results is unique, and refused by a check that cannot see the departure.
	 *
	 * Passing `null` compares against every existing catalog, which is what a creation, a duplication or a
	 * restore into a fresh name needs - there the source stays exactly where it is.
	 *
	 * @param evita the Evita contract instance containing information about the existing catalogs
	 * @param catalogName the name of the catalog to check for availability
	 * @param departingCatalogName catalog the same operation removes, excluded from the comparison, or `null`
	 *                             when the operation removes nothing
	 * @throws CatalogAlreadyPresentException if a catalog with a conflicting name is already present
	 */
	public static void checkCatalogNameIsAvailable(
		@Nonnull EvitaContract evita,
		@Nonnull String catalogName,
		@Nullable String departingCatalogName
	) {
		final Map<NamingConvention, String> newCatalogNameVariants = NamingConvention.generate(catalogName);

		evita.getCatalogNames()
		     .stream()
		     .filter(it -> !it.equals(departingCatalogName))
		     .flatMap(
			     it -> {
				     final Stream<Entry<NamingConvention, String>> nameStream =
					     NamingConvention.generate(it)
					                     .entrySet()
					                     .stream();
				     return nameStream
					     .map(
						     name -> new CatalogNameInConvention(
							     it, name.getKey(),
							     name.getValue()
						     )
					     );
			     }
		     )
		     .filter(
			     nameVariant ->
				     nameVariant
					     .name()
					     .equals(
						     newCatalogNameVariants.get(nameVariant.convention())
					     )
		     )
		     .map(nameVariant -> new CatalogNamingConventionConflict(
			     nameVariant.catalogName(),
			     nameVariant.convention(),
			     nameVariant.name()
		     ))
		     .forEach(
			     conflict -> {
				     throw new CatalogAlreadyPresentException(
					     catalogName, conflict.conflictingCatalogName(),
					     conflict.convention(), conflict.conflictingName()
				     );
			     }
		     );
	}

	/**
	 * Method converts the "unknown" contract implementation and converts it to the "known" {@link GlobalAttributeSchema}
	 * so that the catalog schema can access the internal API of it.
	 */
	@Nonnull
	static GlobalAttributeSchema toAttributeSchema(@Nonnull GlobalAttributeSchemaContract attributeSchemaContract) {
		//noinspection unchecked,rawtypes
		return attributeSchemaContract instanceof GlobalAttributeSchema attributeSchema ?
			attributeSchema :
			GlobalAttributeSchema._internalBuild(
				attributeSchemaContract.getName(),
				attributeSchemaContract.getNameVariants(),
				attributeSchemaContract.getDescription(),
				attributeSchemaContract.getDeprecationNotice(),
				Arrays.stream(Scope.values())
					.map(scope -> new ScopedAttributeUniquenessType(scope, attributeSchemaContract.getUniquenessType(scope)))
					// filter default values
					.filter(it -> it.uniquenessType() != AttributeUniquenessType.NOT_UNIQUE)
					.toArray(ScopedAttributeUniquenessType[]::new),
				Arrays.stream(Scope.values())
					.map(scope -> new ScopedGlobalAttributeUniquenessType(scope, attributeSchemaContract.getGlobalUniquenessType(scope)))
					// filter default values
					.filter(it -> it.uniquenessType() != GlobalAttributeUniquenessType.NOT_UNIQUE)
					.toArray(ScopedGlobalAttributeUniquenessType[]::new),
				Arrays.stream(Scope.values())
					.filter(attributeSchemaContract::isFilterableInScope)
					.toArray(Scope[]::new),
				AttributeSchema.toAcceleratorsArray(attributeSchemaContract.getAcceleratorsInScopes()),
				Arrays.stream(Scope.values())
					.filter(attributeSchemaContract::isSearchableInScope)
					.toArray(Scope[]::new),
				Arrays.stream(Scope.values())
					.filter(attributeSchemaContract::isSortableInScope)
					.toArray(Scope[]::new),
				attributeSchemaContract.isLocalized(),
				attributeSchemaContract.isNullable(),
				attributeSchemaContract.isRepresentative(),
				(Class) attributeSchemaContract.getType(),
				attributeSchemaContract.getDefaultValue(),
				attributeSchemaContract.getIndexedDecimalPlaces(),
				attributeSchemaContract.getConflictResolutionOverride(),
				attributeSchemaContract.getNormalization(),
				attributeSchemaContract.getAnalyzer(), attributeSchemaContract.getLengthPivot(),
				attributeSchemaContract.getSearchWeight()
			);
	}

	private CatalogSchema(
		int version,
		@Nonnull String name,
		@Nonnull Map<NamingConvention, String> nameVariants,
		@Nullable String description,
		@Nullable ConflictResolution conflictResolution,
		@Nonnull Set<CatalogEvolutionMode> catalogEvolutionMode,
		@Nonnull Map<String, GlobalAttributeSchemaContract> attributes,
		@Nonnull Map<String, FulltextLanguageSchemaContract> fulltextLanguages,
		@Nonnull Map<String, FulltextResourceSchemaContract> fulltextResources,
		@Nonnull Map<String, FulltextAnalyzerSchemaContract> fulltextAnalyzers,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		this.version = version;
		this.name = name;
		this.nameVariants = nameVariants;
		this.description = description;
		this.conflictResolution = conflictResolution;
		this.catalogEvolutionMode = Collections.unmodifiableSet(catalogEvolutionMode);
		this.attributes = attributes.entrySet()
			.stream()
			.collect(
				Collectors.toMap(
					Entry::getKey,
					it -> toAttributeSchema(it.getValue())
				)
			);

		this.attributeNameIndex = _internalGenerateNameVariantIndex(this.attributes.values(), GlobalAttributeSchema::getNameVariants);
		// sorted copies keep the iteration order - and so the serialized form - independent of the mutation order
		this.fulltextLanguages = Collections.unmodifiableMap(new TreeMap<>(fulltextLanguages));
		this.fulltextResources = Collections.unmodifiableMap(new TreeMap<>(fulltextResources));
		this.fulltextAnalyzers = Collections.unmodifiableMap(new TreeMap<>(fulltextAnalyzers));
		this.entitySchemaAccessor = entitySchemaAccessor;
	}

	@Override
	public int version() {
		return this.version;
	}

	@Nonnull
	@Override
	public Optional<ConflictResolution> getConflictResolution() {
		return Optional.ofNullable(this.conflictResolution);
	}

	@Nonnull
	@Override
	public Collection<EntitySchemaContract> getEntitySchemas() {
		return this.entitySchemaAccessor.getEntitySchemas();
	}

	@Nonnull
	@Override
	public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
		return this.entitySchemaAccessor.getEntitySchema(entityType);
	}

	@Override
	@Nonnull
	public String getNameVariant(@Nonnull NamingConvention namingConvention) {
		return this.nameVariants.get(namingConvention);
	}

	@Nonnull
	@Override
	public Map<String, GlobalAttributeSchemaContract> getAttributes() {
		// we need EntitySchema to provide access to provide access to internal representations - i.e. whoever has
		// reference to EntitySchema should have access to other internal schema representations as well
		// unfortunately, the Generics in Java is just stupid, and we cannot provide subtype at the place of supertype
		// collection, so we have to work around that issue using generics stripping
		//noinspection unchecked,rawtypes
		return (Map) this.attributes;
	}

	@Nonnull
	@Override
	public Optional<GlobalAttributeSchemaContract> getAttribute(@Nonnull String attributeName) {
		return ofNullable(this.attributes.get(attributeName));
	}

	@Nonnull
	@Override
	public Optional<GlobalAttributeSchemaContract> getAttributeByName(@Nonnull String attributeName, @Nonnull NamingConvention namingConvention) {
		return ofNullable(this.attributeNameIndex.get(attributeName))
			.map(it -> it[namingConvention.ordinal()]);
	}

	@Nonnull
	@Override
	public Map<String, FulltextLanguageSchemaContract> getFulltextLanguages() {
		return this.fulltextLanguages;
	}

	@Nonnull
	@Override
	public Map<String, FulltextResourceSchemaContract> getFulltextResources() {
		return this.fulltextResources;
	}

	@Nonnull
	@Override
	public Map<String, FulltextAnalyzerSchemaContract> getFulltextAnalyzers() {
		return this.fulltextAnalyzers;
	}

	/**
	 * Compares this catalog schema to another schema under the content comparison contract.
	 *
	 * @param otherObject schema to compare against, or null when the other schema is missing
	 * @return whether the schemas differ
	 */
	@Override
	public boolean differsFrom(@Nullable CatalogSchemaContract otherObject) {
		if (this == otherObject) return false;
		if (otherObject == null) return true;
		return !(
			this.version == otherObject.version() &&
				this.name.equals(otherObject.getName()) &&
				this.attributes.equals(otherObject.getAttributes()) &&
				// a change to the catalog-level conflict resolution (e.g. via
				// ModifyCatalogSchemaConflictResolutionMutation alone) is a real schema difference
				Objects.equals(this.conflictResolution, otherObject.getConflictResolution().orElse(null)) &&
				this.fulltextLanguages.equals(otherObject.getFulltextLanguages()) &&
				this.fulltextResources.equals(otherObject.getFulltextResources()) &&
				this.fulltextAnalyzers.equals(otherObject.getFulltextAnalyzers())
		);
	}

	@Override
	public void validate() throws SchemaAlteringException {
		// the catalog's own global attributes are validated here rather than by the collections that adopt them - a
		// global attribute exists even while no collection uses it, and a collection-side check would report the same
		// problem once per adopting collection
		final List<String> errors = Stream.concat(
				this.attributes.values()
					.stream()
					.flatMap(
						attribute -> Stream.concat(
							attribute.validate(),
							FulltextSchemaValidator.validateAnalyzerReference(
								"Global attribute `" + attribute.getName() + "`", attribute.getAnalyzer(),
								this.fulltextAnalyzers
							)
						)
					),
				// analyzers refer to each other and to resources by name: the references are checked on the schema
				// an update produces as a whole, so one update may re-point them and remove the target together
				FulltextSchemaValidator.validate(this.fulltextResources, this.fulltextAnalyzers)
			)
			.map(it -> "\t" + it)
			.toList();
		if (!errors.isEmpty()) {
			throw new InvalidSchemaMutationException(
				"Catalog schema `" + getName() + "` contains validation errors:\n" + String.join("\n", errors)
			);
		}
		final Collection<EntitySchemaContract> entitySchemas = this.entitySchemaAccessor.getEntitySchemas();
		for (EntitySchemaContract entitySchema : entitySchemas) {
			entitySchema.validate(this);
		}
	}

	/**
	 * DTO for passing the identified conflict in catalog names for certain naming convention.
	 */
	record CatalogNamingConventionConflict(
		@Nonnull String conflictingCatalogName,
		@Nonnull NamingConvention convention,
		@Nonnull String conflictingName
	) {
	}

	/**
	 * Represents a catalog name that follows a specific naming convention.
	 *
	 * @param catalogName the original name of the catalog
	 * @param convention  the identification of the convention
	 * @param name        the name of the catalog in particular convention
	 */
	private record CatalogNameInConvention(
		@Nonnull String catalogName,
		@Nonnull NamingConvention convention,
		@Nonnull String name
	) {
	}
}
