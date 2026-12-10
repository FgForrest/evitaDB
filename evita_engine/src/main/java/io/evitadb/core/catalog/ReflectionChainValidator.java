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

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.map.LazyHashMap;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.function.Function;

/**
 * Checks whether a schema update adds reflections whose source is itself a reflected reference.
 * Catalog supplies collection membership and the baseline to compare with the proposed schema.
 */
final class ReflectionChainValidator {
	/** Shared collection of chains for a schema that has none. */
	static final ReflectionChains EMPTY = new ReflectionChains(Map.of(), Map.of());

	/** This class only operates on the supplied schemas and chain sets. */
	private ReflectionChainValidator() {
	}

	/**
	 * Groups outer reflections by the named links they follow. Records collection names by primary key so that
	 * comparison can follow surviving collections across renames. Declarations and membership come from the same
	 * view, which keeps displaced collections and cached bindings out of the scan.
	 *
	 * @param schemas the graph of reference declarations at one point in the update
	 * @param collectionLookup looks up collections in the same view as the schema declarations
	 * @return the reflection chains, their outer names and the collection names for later comparison
	 */
	@Nonnull
	static ReflectionChains collect(
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Function<String, EntityCollection> collectionLookup
	) {
		final Map<ReflectionChainKey, Set<String>> chains = new LazyHashMap<>(2);
		for (final EntitySchemaContract owner : schemas.values()) {
			if (collectionLookup.apply(owner.getName()) == null) {
				continue;
			}
			for (final ReferenceSchemaContract reference : owner.getReferences().values()) {
				if (reference instanceof ReflectedReferenceSchemaContract reflection) {
					collectChain(chains, owner.getName(), reflection, schemas, collectionLookup);
				}
			}
		}
		if (chains.isEmpty()) {
			return EMPTY;
		}
		// A surviving participant may have moved to a collection name that appears in no current chain.
		final Map<Integer, String> collectionNames = CollectionUtils.createHashMap(schemas.size());
		for (final String name : schemas.keySet()) {
			final EntityCollection collection = collectionLookup.apply(name);
			if (collection != null) {
				collectionNames.put(collection.getEntityTypePrimaryKey(), name);
			}
		}
		return new ReflectionChains(Map.copyOf(chains), Map.copyOf(collectionNames));
	}

	/**
	 * Records an outer reflection when its source is reflected and all three collections exist.
	 *
	 * @param chains the chains collected so far
	 * @param outerEntityType the current name of that collection in the supplied schema view
	 * @param reflection the reflection that may be the outer link of a chain
	 * @param schemas the graph of reference declarations
	 * @param collectionLookup looks up collections in the same view as the schema declarations
	 */
	private static void collectChain(
		@Nonnull Map<ReflectionChainKey, Set<String>> chains,
		@Nonnull String outerEntityType,
		@Nonnull ReflectedReferenceSchemaContract reflection,
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Function<String, EntityCollection> collectionLookup
	) {
		final String sourceEntityType = reflection.getReferencedEntityType();
		final EntitySchemaContract sourceSchema = schemas.get(sourceEntityType);
		if (sourceSchema == null || collectionLookup.apply(sourceEntityType) == null) {
			return;
		}
		final ReferenceSchemaContract source = sourceSchema.getReferences().get(reflection.getReflectedReferenceName());
		if (!(source instanceof ReflectedReferenceSchemaContract reflectedSource)) {
			return;
		}
		final String originalEntityType = reflectedSource.getReferencedEntityType();
		if (collectionLookup.apply(originalEntityType) == null) {
			return;
		}
		final ReflectionChainKey key = new ReflectionChainKey(
			outerEntityType,
			new QualifiedReferenceName(sourceEntityType, source.getName()),
			new QualifiedReferenceName(originalEntityType, reflectedSource.getReflectedReferenceName())
		);
		chains.computeIfAbsent(key, ignored -> CollectionUtils.createHashSet(1)).add(reflection.getName());
	}

	/**
	 * Refuses growth in the number of outer reflections following the same chain after following collection
	 * renames in the baseline. Existing outer names may change while their count stays the same. When several
	 * chains grow, the refusal names the first by the outer reflection's qualified name, so the message is
	 * independent of the order of the chain map.
	 *
	 * @param current the chains in the proposed schema and the outer names for each chain
	 * @param previous the chains and outer names in the schema the update builds on
	 * @throws InvalidSchemaMutationException when a chain has more outer reflections than in `previous`
	 */
	static void refuseNewChains(
		@Nonnull ReflectionChains current,
		@Nonnull ReflectionChains previous
	) {
		if (current.chains.isEmpty()) {
			return;
		}
		final Map<ReflectionChainKey, Set<String>> previousChains = previous.chainsWithCurrentNames(current);
		// the chain map iterates in no stable order, so when several chains grow the refusal names the first by name
		QualifiedReferenceName refusedOuter = null;
		ReflectionChainKey refusedChain = null;
		for (final Entry<ReflectionChainKey, Set<String>> entry : current.chains.entrySet()) {
			final ReflectionChainKey chain = entry.getKey();
			final Set<String> outerNames = entry.getValue();
			final Set<String> previousNames = previousChains.getOrDefault(chain, Set.of());
			if (outerNames.size() > previousNames.size()) {
				final QualifiedReferenceName outer = new QualifiedReferenceName(
					chain.outerEntityType(),
					outerNames.stream()
						.filter(name -> !previousNames.contains(name))
						.min(String::compareTo)
						.orElseThrow()
				);
				if (refusedChain == null || precedes(outer, chain, refusedOuter, refusedChain)) {
					refusedOuter = outer;
					refusedChain = chain;
				}
			}
		}
		if (refusedChain != null) {
			throw new InvalidSchemaMutationException(
				"Reflected reference `" + refusedOuter + "` cannot reflect `" + refusedChain.source() +
					"`, which itself reflects `" + refusedChain.original() + "`."
			);
		}
	}

	/**
	 * Tells whether a new chain comes before another in the order a refusal picks the chain it names: by the outer
	 * reflection, which the message names first, then by the source and the original it follows.
	 *
	 * @param outer the outer reflection of the chain
	 * @param chain the chain
	 * @param otherOuter the outer reflection of the other chain
	 * @param otherChain the other chain
	 * @return true when the chain comes first
	 */
	private static boolean precedes(
		@Nonnull QualifiedReferenceName outer,
		@Nonnull ReflectionChainKey chain,
		@Nonnull QualifiedReferenceName otherOuter,
		@Nonnull ReflectionChainKey otherChain
	) {
		int order = outer.compareTo(otherOuter);
		if (order == 0) {
			order = chain.source().compareTo(otherChain.source());
		}
		if (order == 0) {
			order = chain.original().compareTo(otherChain.original());
		}
		return order < 0;
	}

	/**
	 * The reflection chains and their outer names at one point in a catalog's schema history.
	 * The validator owns the map and its sets, and never modifies them after collecting them.
	 */
	static final class ReflectionChains {
		/** Outer reference names grouped by the collection and reference names along each chain. */
		private final Map<ReflectionChainKey, Set<String>> chains;
		/** Collection names by primary key in the same schema view as the chains. */
		private final Map<Integer, String> collectionNames;

		/**
		 * Holds the result of a scan for comparison with another schema.
		 *
		 * @param chains the chains and outer names collected from the schema
		 * @param collectionNames the names of collections in the supplied view, by primary key
		 */
		private ReflectionChains(
			@Nonnull Map<ReflectionChainKey, Set<String>> chains,
			@Nonnull Map<Integer, String> collectionNames
		) {
			this.chains = chains;
			this.collectionNames = collectionNames;
		}

		/**
		 * Follows surviving collections by primary key. A chain through a removed collection keeps that participant's
		 * old name when the name is free or held by a newly created collection. A survivor taking the name discards
		 * the removed collection's allowance.
		 *
		 * @param current the chains and collection names in the proposed schema view
		 * @return the eligible baseline chains under the proposed collection names
		 */
		@Nonnull
		private Map<ReflectionChainKey, Set<String>> chainsWithCurrentNames(@Nonnull ReflectionChains current) {
			final Map<String, String> renamedCollections = new LazyHashMap<>(2);
			for (final Entry<Integer, String> entry : this.collectionNames.entrySet()) {
				final String oldName = entry.getValue();
				final String currentName = current.collectionNames.get(entry.getKey());
				if (currentName != null && !currentName.equals(oldName)) {
					renamedCollections.put(oldName, currentName);
				}
			}
			if (renamedCollections.isEmpty()) {
				return this.chains;
			}
			// A survivor can take a removed collection's name only by renaming to it.
			final Set<String> renameTargets = Set.copyOf(renamedCollections.values());
			final Set<String> displacedNames = CollectionUtils.createHashSet(renameTargets.size());
			for (final Entry<Integer, String> entry : this.collectionNames.entrySet()) {
				if (renameTargets.contains(entry.getValue()) && !current.collectionNames.containsKey(entry.getKey())) {
					displacedNames.add(entry.getValue());
				}
			}
			final Map<ReflectionChainKey, Set<String>> translated = CollectionUtils.createHashMap(this.chains.size());
			for (final Entry<ReflectionChainKey, Set<String>> entry : this.chains.entrySet()) {
				final ReflectionChainKey chain = entry.getKey();
				if (!chain.involvesAnyCollection(displacedNames)) {
					translated.put(chain.withRenamedCollections(renamedCollections), entry.getValue());
				}
			}
			return translated;
		}
	}

	/**
	 * Identifies a chain by its collection names and source links. The outer reference has its own name.
	 *
	 * @param outerEntityType the collection holding the outer reflection
	 * @param source the immediate source of the outer reflection
	 * @param original the source reflected by the immediate source
	 */
	private record ReflectionChainKey(
		@Nonnull String outerEntityType,
		@Nonnull QualifiedReferenceName source,
		@Nonnull QualifiedReferenceName original
	) {
		/** Tells whether any of the chain's three participants belongs to the supplied collection names. */
		private boolean involvesAnyCollection(@Nonnull Set<String> names) {
			return names.contains(this.outerEntityType) || names.contains(this.source.entityType()) ||
				names.contains(this.original.entityType());
		}

		/** Applies the old-to-current collection names to each participant of this chain. */
		@Nonnull
		private ReflectionChainKey withRenamedCollections(@Nonnull Map<String, String> renamedCollections) {
			return new ReflectionChainKey(
				renamedCollections.getOrDefault(this.outerEntityType, this.outerEntityType),
				this.source.withRenamedCollection(renamedCollections),
				this.original.withRenamedCollection(renamedCollections)
			);
		}
	}

	/**
	 * A reference and its owner. Either name can contain a dot, so the two components are kept separately.
	 *
	 * @param entityType the collection holding the reference
	 * @param referenceName the name of the reference in that collection
	 */
	private record QualifiedReferenceName(@Nonnull String entityType, @Nonnull String referenceName)
		implements Comparable<QualifiedReferenceName> {

		/** Follows this reference's owner to its current name while keeping the reference name. */
		@Nonnull
		private QualifiedReferenceName withRenamedCollection(@Nonnull Map<String, String> renamedCollections) {
			final String currentName = renamedCollections.get(this.entityType);
			return currentName == null ? this : new QualifiedReferenceName(currentName, this.referenceName);
		}

		/** Orders by the owning collection first, then by the reference name. */
		@Override
		public int compareTo(@Nonnull QualifiedReferenceName other) {
			final int order = this.entityType.compareTo(other.entityType);
			return order == 0 ? this.referenceName.compareTo(other.referenceName) : order;
		}

		/** Formats the qualified name for schema errors. */
		@Nonnull
		@Override
		public String toString() {
			return this.entityType + "." + this.referenceName;
		}
	}
}
