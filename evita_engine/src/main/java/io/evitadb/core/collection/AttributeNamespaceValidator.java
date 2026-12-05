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

package io.evitadb.core.collection;

import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.requestResponse.schema.builder.InternalSchemaBuilderHelper
	.checkNamesAreUniqueInAllNamingConventions;

/**
 * Compares attribute and compound names on schema candidates using the builder's comparison and error.
 * An existing clash is permitted until an update introduces a new conflicting name.
 *
 * {@link EntityCollection#updateSchema} runs these checks only for an update applied by a session - never for a
 * replayed mutation or a schema read from storage - so a catalog that already holds such a pair still loads.
 */
final class AttributeNamespaceValidator {

	/** Contains only static checks. */
	private AttributeNamespaceValidator() {
	}

	/**
	 * Checks only declarations made on the owner, so a reflected edit is checked even with no available source.
	 *
	 * @param before the owner before the step, or `null` when the step creates it
	 * @param after the owner after the step, or `null` when the step removes or renames it
	 */
	static void checkDeclarations(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> before,
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> after
	) {
		check(before, after, true);
	}

	/**
	 * Checks the effective namespace once the finished update rebinds a reflected reference.
	 *
	 * @param before the reflection before the update, or `null` when its name is new to the update, so that every
	 *               name it exposes counts as new
	 * @param rebound the reflection rebound to the current state of the reference it reflects
	 */
	static void checkEffective(@Nullable ReferenceSchemaContract before, @Nonnull ReflectedReferenceSchema rebound) {
		check(before, rebound, false);
	}

	/**
	 * Reports newly introduced names with the same comparison and message as the builder.
	 *
	 * @param before the previous schema, or `null` when there was none
	 * @param after the updated schema, or `null` when there is none
	 * @param declarationsOnly whether to ignore inherited names
	 */
	private static void check(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> before,
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> after,
		boolean declarationsOnly
	) {
		if (after == null || before == after) {
			return;
		}
		final Map<String, ? extends AttributeSchemaContract> attributes = attributesOf(after, declarationsOnly);
		final Map<String, ? extends SortableAttributeCompoundSchemaContract> compounds =
			compoundsOf(after, declarationsOnly);
		if (attributes.isEmpty() || compounds.isEmpty()) {
			return;
		}
		final Set<String> previousAttributes = attributesOf(before, declarationsOnly).keySet();
		final Set<String> previousCompounds = compoundsOf(before, declarationsOnly).keySet();
		for (final SortableAttributeCompoundSchemaContract compound : compounds.values()) {
			if (!previousCompounds.contains(compound.getName())) {
				checkNamesAreUniqueInAllNamingConventions(
					attributes.values().stream(), compound,
					(attribute, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
						attribute, compound, variant.getKey(), variant.getValue()
					)
				);
			}
		}
		for (final AttributeSchemaContract attribute : attributes.values()) {
			if (!previousAttributes.contains(attribute.getName())) {
				checkNamesAreUniqueInAllNamingConventions(
					compounds.values().stream(), attribute,
					(compound, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
						compound, attribute, variant.getKey(), variant.getValue()
					)
				);
			}
		}
	}

	/**
	 * Returns the attributes the schema exposes: only a reflection's own declarations when `declarationsOnly` is set
	 * or the reflection is unbound, otherwise all of them, the inherited ones included. A bound reflection is read as
	 * it is, which relies on it carrying the names it inherits, as the binding at catalog load and the rebinding in
	 * {@link EntityCollection#updateSchema} leave it - a renamed reflection included.
	 *
	 * @param schema the schema, or `null` for none
	 * @param declarationsOnly whether to ignore inherited names
	 * @return attributes by name, empty for `null`
	 */
	@Nonnull
	private static Map<String, ? extends AttributeSchemaContract> attributesOf(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> schema, boolean declarationsOnly
	) {
		if (schema instanceof ReflectedReferenceSchema reflection &&
			exposesOnlyDeclarations(reflection, declarationsOnly)) {
			return reflection.getDeclaredAttributes();
		}
		return schema == null ? Map.of() : schema.getAttributes();
	}

	/**
	 * Returns the compounds the schema exposes, under the rule and premise described at {@link #attributesOf}.
	 *
	 * @param schema the schema, or `null` for none
	 * @param declarationsOnly whether to ignore inherited names
	 * @return compounds by name, empty for `null`
	 */
	@Nonnull
	private static Map<String, ? extends SortableAttributeCompoundSchemaContract> compoundsOf(
		@Nullable SortableAttributeCompoundSchemaProvider<?, ?> schema, boolean declarationsOnly
	) {
		if (schema instanceof ReflectedReferenceSchema reflection &&
			exposesOnlyDeclarations(reflection, declarationsOnly)) {
			return reflection.getDeclaredSortableAttributeCompounds();
		}
		return schema == null ? Map.of() : schema.getSortableAttributeCompounds();
	}

	/**
	 * Decides whether a reflection is read by its own declarations only. An unbound reflection is, because it cannot
	 * answer the names it inherits.
	 *
	 * @param reflection the reflected reference being read
	 * @param declarationsOnly whether to ignore inherited names
	 * @return whether to read only the declarations
	 */
	private static boolean exposesOnlyDeclarations(
		@Nonnull ReflectedReferenceSchema reflection, boolean declarationsOnly
	) {
		return declarationsOnly || !reflection.isReflectedReferenceAvailable();
	}
}
