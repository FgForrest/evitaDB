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

import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.SortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	ModifySortableAttributeCompoundSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.
	RemoveSortableAttributeCompoundSchemaMutation;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Refuses sortable attribute compounds whose sort index could not order their elements. The sort index of a compound
 * compares the values of all its elements, so every element must be primitive, `Comparable`, `Currency` or `Locale` -
 * the rule `SortIndex#assertComparable` applies to each element type when the sort index of the compound is built.
 * Attributes of type `Predecessor` or `ReferencedEntityPredecessor` fail it.
 *
 * The schema builder checks a compound it creates, a global attribute type change is checked against every consuming
 * entity before it cascades, and `EntityCollection#updateSchema` checks the finished entity schema once, after all
 * child mutations of the update. That last check covers only the compounds the update affects, so a compound stored
 * before this rule existed does not block unrelated schema changes of its entity.
 */
public final class SortableAttributeCompoundSchemaValidator {

	/** Utility class. */
	private SortableAttributeCompoundSchemaValidator() {
	}

	/**
	 * Checks compounds whose definition or element types changed in the entity or any of its references.
	 *
	 * @param original the schema before the mutation
	 * @param updated the schema after all child mutations
	 * @param mutations the child mutations applied in order
	 * @throws SortableAttributeCompoundSchemaException when an affected compound has an unsupported element type
	 */
	public static void checkChangedCompounds(
		@Nonnull EntitySchemaContract original,
		@Nonnull EntitySchemaContract updated,
		@Nonnull LocalEntitySchemaMutation... mutations
	) {
		checkChangedCompounds(original, updated, Set.of(), Set.of(), mutations);
	}

	/**
	 * Matches compounds to their original definitions through renames and checks affected compounds.
	 * During preflight, some inputs may still reflect the start of the batch, so the compounds that depend on them are
	 * skipped here and left to the check of the finished schema
	 * ({@link #checkChangedCompounds(EntitySchemaContract, EntitySchemaContract, LocalEntitySchemaMutation...)}),
	 * which passes no stale names.
	 *
	 * @param original the schema before the mutation
	 * @param updated the schema after applying the mutations
	 * @param staleEntityAttributes entity attribute names whose definitions may change earlier in the batch; entity
	 *                              compounds made of any of them are skipped
	 * @param staleReferenceSources source entity types changed earlier in the batch; all compounds of a reflected
	 *                              reference to any of them are skipped
	 * @param mutations the child mutations applied in order
	 * @throws SortableAttributeCompoundSchemaException when an affected compound has an unsupported element type
	 */
	public static void checkChangedCompounds(
		@Nonnull EntitySchemaContract original,
		@Nonnull EntitySchemaContract updated,
		@Nonnull Set<String> staleEntityAttributes,
		@Nonnull Set<String> staleReferenceSources,
		@Nonnull LocalEntitySchemaMutation... mutations
	) {
		final Map<String, String> entityCompoundOrigins = CollectionUtils.createHashMap(0);
		final Map<String, String> referenceOrigins = CollectionUtils.createHashMap(0);
		final Map<String, Map<String, String>> referenceCompoundOrigins = CollectionUtils.createHashMap(0);
		for (final LocalEntitySchemaMutation mutation : mutations) {
			if (mutation instanceof ModifyReferenceSchemaNameMutation rename &&
				!rename.getName().equals(rename.getNewName())) {
				final String oldName = rename.getName();
				final String newName = rename.getNewName();
				referenceOrigins.put(newName, referenceOrigins.getOrDefault(oldName, oldName));
				referenceOrigins.put(oldName, null);
				final Map<String, String> compoundOrigins = referenceCompoundOrigins.remove(oldName);
				if (compoundOrigins != null) {
					referenceCompoundOrigins.put(newName, compoundOrigins);
				}
			} else if (mutation instanceof RemoveReferenceSchemaMutation remove) {
				referenceOrigins.put(remove.getName(), null);
				referenceCompoundOrigins.remove(remove.getName());
			} else if (mutation instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapper) {
				trackCompoundOrigin(
					referenceCompoundOrigins.computeIfAbsent(
						wrapper.getName(), name -> CollectionUtils.createHashMap(0)
					),
					wrapper.getSortableAttributeCompoundSchemaMutation()
				);
			} else if (mutation instanceof SortableAttributeCompoundSchemaMutation compoundMutation) {
				trackCompoundOrigin(entityCompoundOrigins, compoundMutation);
			}
		}

		checkCompounds(original, updated, staleEntityAttributes, entityCompoundOrigins);
		for (final ReferenceSchemaContract reference : updated.getReferences().values()) {
			final String referenceName = reference.getName();
			final String originalName = referenceOrigins.getOrDefault(referenceName, referenceName);
			final ReferenceSchemaContract originalReference =
				originalName == null ? null : original.getReferences().get(originalName);
			if (!hasStaleSource(originalReference, staleReferenceSources) &&
				!hasStaleSource(reference, staleReferenceSources)) {
				checkCompounds(
					originalReference,
					reference,
					Set.of(),
					referenceCompoundOrigins.getOrDefault(referenceName, Map.of())
				);
			}
		}
	}

	/**
	 * Records the original name of a compound after a rename or removal.
	 *
	 * @param origins original names by current compound name, with null for a removed definition
	 * @param mutation the applied compound mutation
	 */
	private static void trackCompoundOrigin(
		@Nonnull Map<String, String> origins,
		@Nonnull SortableAttributeCompoundSchemaMutation mutation
	) {
		if (mutation instanceof ModifySortableAttributeCompoundSchemaNameMutation rename) {
			// Move the origin to the new name and leave no origin for a compound created at the old name.
			origins.put(rename.getNewName(), origins.getOrDefault(rename.getName(), rename.getName()));
			if (!rename.getName().equals(rename.getNewName())) {
				origins.put(rename.getName(), null);
			}
		} else if (mutation instanceof RemoveSortableAttributeCompoundSchemaMutation remove) {
			origins.put(remove.getName(), null);
		}
	}

	/**
	 * Compares a compound with its original definition, allowing its name to change.
	 *
	 * @param original the original compound, if any
	 * @param updated the finished compound
	 * @return whether the definition matches
	 */
	private static boolean hasSameDefinition(
		@Nullable SortableAttributeCompoundSchemaContract original,
		@Nonnull SortableAttributeCompoundSchemaContract updated
	) {
		if (original == null || original.getName().equals(updated.getName())) {
			return updated.equals(original);
		}
		return original.getClass() == updated.getClass() &&
			Objects.equals(original.getDescription(), updated.getDescription()) &&
			Objects.equals(original.getDeprecationNotice(), updated.getDeprecationNotice()) &&
			original.getIndexedInScopes().equals(updated.getIndexedInScopes()) &&
			original.getAttributeElements().equals(updated.getAttributeElements());
	}

	/**
	 * Checks whether a reflected reference depends on a source changed earlier in a batch.
	 *
	 * @param reference the reference to inspect, if present
	 * @param staleSources source entity types changed earlier in the batch
	 * @return whether the reference's effective schema may be out of date
	 */
	private static boolean hasStaleSource(
		@Nullable ReferenceSchemaContract reference,
		@Nonnull Set<String> staleSources
	) {
		return reference instanceof ReflectedReferenceSchema &&
			staleSources.contains(reference.getReferencedEntityType());
	}

	/**
	 * Checks the compounds a global type mutation would affect in a consuming entity.
	 *
	 * @param consumer the entity that uses the global attribute; it must hold the attribute named `attributeName`
	 * @param attributeName the name of the global attribute
	 * @param newType the type the cascade will set
	 * @throws SortableAttributeCompoundSchemaException when an affected compound has an unsupported element type
	 */
	public static void checkGlobalTypeChange(
		@Nonnull EntitySchemaContract consumer,
		@Nonnull String attributeName,
		@Nonnull Class<?> newType
	) {
		final Map<String, ? extends AttributeSchemaContract> attributes = consumer.getAttributes();
		if (attributes.get(attributeName).getType().equals(newType)) {
			return;
		}
		for (final SortableAttributeCompoundSchemaContract compound :
			consumer.getSortableAttributeCompoundsForAttribute(attributeName)) {
			for (final AttributeElement element : compound.getAttributeElements()) {
				final String name = element.attributeName();
				final AttributeSchemaContract attribute = attributes.get(name);
				if (attribute != null) {
					checkElementType(compound, name, attributeName.equals(name) ? newType : attribute.getType());
				}
			}
		}
	}

	/**
	 * Checks changed compounds within one entity or reference scope.
	 *
	 * @param original the original scope, if it existed
	 * @param updated the finished scope
	 * @param staleAttributes attributes whose types may change before this mutation runs
	 * @param compoundOrigins original names by current compound name, with null for a removed definition
	 * @throws SortableAttributeCompoundSchemaException when an affected compound has an unsupported element type
	 */
	private static void checkCompounds(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> original,
		@Nonnull SortableAttributeCompoundSchemaProvider<?, ?> updated,
		@Nonnull Set<String> staleAttributes,
		@Nonnull Map<String, String> compoundOrigins
	) {
		if (original == updated) {
			return;
		}
		final Map<String, ? extends SortableAttributeCompoundSchemaContract> updatedCompounds = compoundsOf(updated);
		if (updatedCompounds.isEmpty()) {
			return;
		}
		final Map<String, ? extends SortableAttributeCompoundSchemaContract> originalCompounds = compoundsOf(original);
		final Map<String, ? extends AttributeSchemaContract> originalAttributes = attributesOf(original);
		final Map<String, ? extends AttributeSchemaContract> updatedAttributes = attributesOf(updated);
		for (final SortableAttributeCompoundSchemaContract compound : updatedCompounds.values()) {
			if (hasStaleElement(compound, staleAttributes)) {
				continue;
			}
			final SortableAttributeCompoundSchemaContract originalCompound =
				findOriginalCompound(original, updated, compound.getName(), originalCompounds, compoundOrigins);
			if (isAffected(originalCompound, compound, originalAttributes, updatedAttributes)) {
				checkElementTypes(compound, updatedAttributes);
			}
		}
	}

	/**
	 * Finds the definition a finished compound had in the original scope, following a rename to its original name.
	 *
	 * @param original the original scope, if it existed
	 * @param updated the finished scope
	 * @param compoundName the name of the finished compound
	 * @param originalCompounds the compounds of the original scope by name
	 * @param compoundOrigins original names by current compound name, with null for a removed definition
	 * @return the original definition, or null when the compound has none
	 */
	@Nullable
	private static SortableAttributeCompoundSchemaContract findOriginalCompound(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> original,
		@Nonnull SortableAttributeCompoundSchemaProvider<?, ?> updated,
		@Nonnull String compoundName,
		@Nonnull Map<String, ? extends SortableAttributeCompoundSchemaContract> originalCompounds,
		@Nonnull Map<String, String> compoundOrigins
	) {
		final String originalName = compoundOrigins.getOrDefault(compoundName, compoundName);
		if (originalName == null) {
			return null;
		}
		if (original instanceof ReflectedReferenceSchema originalReference &&
			updated instanceof ReflectedReferenceSchema updatedReference &&
			compoundOrigins.containsKey(compoundName) &&
			updatedReference.getDeclaredSortableAttributeCompound(compoundName).isPresent()) {
			// Local renames can only trace back to declarations on the same reflected reference.
			return originalReference.getDeclaredSortableAttributeCompound(originalName).orElse(null);
		}
		return originalCompounds.get(originalName);
	}

	/**
	 * Checks whether a compound is made of an attribute whose definition is not current yet.
	 *
	 * @param compound the compound to inspect
	 * @param staleAttributes attributes whose types may change before this mutation runs
	 * @return whether any element of the compound is stale
	 */
	private static boolean hasStaleElement(
		@Nonnull SortableAttributeCompoundSchemaContract compound,
		@Nonnull Set<String> staleAttributes
	) {
		return !staleAttributes.isEmpty() && compound.getAttributeElements().stream()
			.anyMatch(element -> staleAttributes.contains(element.attributeName()));
	}

	/**
	 * Decides whether an update affects a compound: the compound is new, its definition changed, or one of its
	 * elements is an attribute that is new under its name (created or renamed into the slot) or retyped.
	 *
	 * @param originalCompound the original definition of the compound, or null when the compound is new
	 * @param compound the finished compound
	 * @param originalAttributes the attributes of the original scope
	 * @param updatedAttributes the attributes of the finished scope
	 * @return whether the element types of the compound must be checked
	 */
	private static boolean isAffected(
		@Nullable SortableAttributeCompoundSchemaContract originalCompound,
		@Nonnull SortableAttributeCompoundSchemaContract compound,
		@Nonnull Map<String, ? extends AttributeSchemaContract> originalAttributes,
		@Nonnull Map<String, ? extends AttributeSchemaContract> updatedAttributes
	) {
		return !hasSameDefinition(originalCompound, compound) ||
			compound.getAttributeElements().stream().anyMatch(element -> {
				final String name = element.attributeName();
				final AttributeSchemaContract oldAttribute = originalAttributes.get(name);
				final AttributeSchemaContract newAttribute = updatedAttributes.get(name);
				return newAttribute != null &&
					(oldAttribute == null || !oldAttribute.getType().equals(newAttribute.getType()));
			});
	}

	/**
	 * Verifies the type of every compound element whose attribute exists in the finished scope.
	 *
	 * @param compound the compound to check
	 * @param attributes the attributes of the finished scope
	 * @throws SortableAttributeCompoundSchemaException when an element type cannot be compared
	 */
	private static void checkElementTypes(
		@Nonnull SortableAttributeCompoundSchemaContract compound,
		@Nonnull Map<String, ? extends AttributeSchemaContract> attributes
	) {
		for (final AttributeElement element : compound.getAttributeElements()) {
			final String name = element.attributeName();
			final AttributeSchemaContract attribute = attributes.get(name);
			if (attribute != null) {
				checkElementType(compound, name, attribute.getType());
			}
		}
	}

	/**
	 * Reads attributes without requiring a reflected reference to be bound.
	 *
	 * @param schema the attribute owner, if present
	 * @return the effective attributes, or the declared attributes if the source is unavailable
	 */
	@Nonnull
	private static Map<String, ? extends AttributeSchemaContract> attributesOf(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> schema
	) {
		if (schema instanceof ReflectedReferenceSchema reflected && !reflected.isReflectedReferenceAvailable()) {
			return reflected.getDeclaredAttributes();
		}
		return schema == null ? Map.of() : schema.getAttributes();
	}

	/**
	 * Reads compounds without requiring a reflected reference to be bound.
	 *
	 * @param schema the compound owner, if present
	 * @return the effective compounds, or the declared compounds if the source is unavailable
	 */
	@Nonnull
	private static Map<String, ? extends SortableAttributeCompoundSchemaContract> compoundsOf(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> schema
	) {
		if (schema instanceof ReflectedReferenceSchema reflected && !reflected.isReflectedReferenceAvailable()) {
			return reflected.getDeclaredSortableAttributeCompounds();
		}
		return schema == null ? Map.of() : schema.getSortableAttributeCompounds();
	}

	/**
	 * Checks whether a sort index can compare values of the supplied type.
	 *
	 * @param type the attribute type
	 * @return whether the type is supported by a sort index
	 */
	public static boolean isSortComparable(@Nonnull Class<?> type) {
		return type.isPrimitive() ||
			Comparable.class.isAssignableFrom(type) ||
			Currency.class.isAssignableFrom(type) ||
			Locale.class.isAssignableFrom(type);
	}

	/**
	 * Verifies that an element can be compared in its compound's sort index.
	 *
	 * @param compound the compound containing the element
	 * @param attributeName the name of the element's attribute
	 * @param type the type of the element's attribute
	 * @throws SortableAttributeCompoundSchemaException when the type cannot be compared
	 */
	public static void checkElementType(
		@Nonnull SortableAttributeCompoundSchemaContract compound,
		@Nonnull String attributeName,
		@Nonnull Class<?> type
	) {
		if (!isSortComparable(type)) {
			throw new SortableAttributeCompoundSchemaException(
				"Attribute `" + attributeName + "` of type `" + type.getSimpleName() +
					"` cannot be used in sortable attribute compound `" + compound.getName() + "`!",
				compound
			);
		}
	}
}
