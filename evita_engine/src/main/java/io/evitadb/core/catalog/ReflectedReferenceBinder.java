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

package io.evitadb.core.catalog;

import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Resolves the inherited values of reflected references against the current collection schemas. Binding produces
 * schema copies and leaves installation and storage to the caller.
 */
public final class ReflectedReferenceBinder {

	/** Contains only binding operations. */
	private ReflectedReferenceBinder() {
	}

	/**
	 * Binds unbound reflections and reflections whose source has changed. A change that addresses either end
	 * also forces a fresh binding. A missing source or a cycle leaves that reflection unchanged.
	 *
	 * @param schema the schema whose reflected references are considered
	 * @param schemaLookup finds other collection schemas by entity type
	 * @param bindingMode determines whether newly indexed scopes receive default components
	 * @param addressedReferences names of references addressed by the change, keyed by their owner entity type
	 * @return the rebound schema, or the same instance when no reflection was rebound
	 */
	@Nonnull
	public static EntitySchema bind(
		@Nonnull EntitySchema schema,
		@Nonnull Function<String, Optional<? extends EntitySchemaContract>> schemaLookup,
		@Nonnull BindingMode bindingMode,
		@Nonnull Map<String, Set<String>> addressedReferences
	) {
		final List<ReferenceSchemaContract> rebound = new ArrayList<>();
		for (final ReferenceSchemaContract reference : schema.getReferences().values()) {
			if (reference instanceof ReflectedReferenceSchema reflection) {
				final ReflectedReferenceSchema resolved = resolve(
					schema, reflection, schemaLookup, bindingMode, addressedReferences,
					CollectionUtils.createHashSet(4)
				);
				if (resolved != null && resolved != reflection) {
					rebound.add(resolved);
				}
			}
		}
		return rebound.isEmpty() ? schema :
			schema.withReplacedReferenceSchema(rebound.toArray(ReferenceSchemaContract[]::new));
	}

	/**
	 * Follows a reflection to its source, resolving any reflected intermediates from their declarations first.
	 * Even an already bound intermediate may hold the old state of its source. Its fresh binding also
	 * refreshes the outer reflection when the intermediate still compares equal by value.
	 *
	 * @param owner the schema holding the reflection, also used to look up its self-references
	 * @param reflection the reflection whose source is being resolved
	 * @param schemaLookup finds other collection schemas by entity type
	 * @param bindingMode determines whether newly indexed scopes receive default components
	 * @param addressedReferences names of references addressed by the change, keyed by their owner entity type
	 * @param visited owner and reference names seen while following this chain
	 * @return the resolved reflection, or null when the source is missing or the chain has a cycle
	 */
	@Nullable
	private static ReflectedReferenceSchema resolve(
		@Nonnull EntitySchemaContract owner,
		@Nonnull ReflectedReferenceSchema reflection,
		@Nonnull Function<String, Optional<? extends EntitySchemaContract>> schemaLookup,
		@Nonnull BindingMode bindingMode,
		@Nonnull Map<String, Set<String>> addressedReferences,
		@Nonnull Set<Entry<String, String>> visited
	) {
		if (!visited.add(Map.entry(owner.getName(), reflection.getName()))) {
			return null;
		}
		final String sourceOwner = reflection.getReferencedEntityType();
		final EntitySchemaContract sourceSchema = sourceOwner.equals(owner.getName()) ?
			owner : schemaLookup.apply(sourceOwner).orElse(null);
		if (sourceSchema == null) {
			return null;
		}
		final ReferenceSchemaContract source = sourceSchema.getReferences().get(reflection.getReflectedReferenceName());
		final ReferenceSchemaContract resolvedSource = source instanceof ReflectedReferenceSchema intermediate ?
			resolve(sourceSchema, intermediate, schemaLookup, bindingMode, addressedReferences, visited) : source;
		if (resolvedSource == null) {
			return null;
		}
		if (reflection.isBoundTo(resolvedSource) && source == resolvedSource &&
			!isAddressed(addressedReferences, owner.getName(), reflection.getName()) &&
			!isAddressed(addressedReferences, sourceOwner, resolvedSource.getName())) {
			return reflection;
		}
		return switch (bindingMode) {
			case STORED_STATE -> reflection.withReferencedSchema(resolvedSource);
			case LIVE_CHANGE -> reflection.withReferencedSchemaAfterSchemaChange(resolvedSource);
		};
	}

	/**
	 * Tells whether the change addresses a reference, which then gets a fresh binding even when its source is equal.
	 *
	 * @param addressedReferences names of references addressed by the change, keyed by their owner entity type
	 * @param ownerName the entity type holding the reference
	 * @param referenceName the name of the reference
	 * @return true when the change addresses the reference
	 */
	private static boolean isAddressed(
		@Nonnull Map<String, Set<String>> addressedReferences,
		@Nonnull String ownerName,
		@Nonnull String referenceName
	) {
		return addressedReferences.getOrDefault(ownerName, Set.of()).contains(referenceName);
	}

	/** Selects how binding treats indexed scopes whose components are absent. */
	public enum BindingMode {
		/** Preserves stored scopes as written, including scopes without components. */
		STORED_STATE,
		/** Fills default components in newly indexed scopes during a catalog change. */
		LIVE_CHANGE
	}
}
