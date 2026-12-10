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
	static final ReflectionChains EMPTY = new ReflectionChains(Map.of());

	/** This class only operates on the supplied schemas and chain sets. */
	private ReflectionChainValidator() {
	}

	/**
	 * Groups outer reflections by the links they follow. Collection primary keys preserve a chain's identity
	 * across collection renames. Declarations and membership come from the same view so a displaced collection
	 * or a cached binding cannot supply the source of a chain.
	 *
	 * @param schemas the graph of reference declarations at one point in the update
	 * @param collectionLookup looks up collections in the same view as the schema declarations
	 * @return the reflection chains and their outer names for later comparison
	 */
	@Nonnull
	static ReflectionChains collect(
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Function<String, EntityCollection> collectionLookup
	) {
		final Map<ReflectionChainKey, ReflectedReferenceChain> chains = new LazyHashMap<>(2);
		for (final EntitySchemaContract owner : schemas.values()) {
			final EntityCollection outerCollection = collectionLookup.apply(owner.getName());
			if (outerCollection == null) {
				continue;
			}
			for (final ReferenceSchemaContract reference : owner.getReferences().values()) {
				if (reference instanceof ReflectedReferenceSchemaContract reflection) {
					collectChain(chains, outerCollection.getEntityTypePrimaryKey(), owner.getName(),
						reflection, schemas, collectionLookup);
				}
			}
		}
		return chains.isEmpty() ? EMPTY : new ReflectionChains(Map.copyOf(chains));
	}

	/**
	 * Records an outer reflection when its source is reflected and all three collections exist.
	 *
	 * @param chains the chains collected so far
	 * @param outerCollectionKey the primary key of the collection holding the outer reflection
	 * @param outerEntityType the current name of that collection in the supplied schema view
	 * @param reflection the reflection that may be the outer link of a chain
	 * @param schemas the graph of reference declarations
	 * @param collectionLookup looks up collections in the same view as the schema declarations
	 */
	private static void collectChain(
		@Nonnull Map<ReflectionChainKey, ReflectedReferenceChain> chains,
		int outerCollectionKey,
		@Nonnull String outerEntityType,
		@Nonnull ReflectedReferenceSchemaContract reflection,
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Function<String, EntityCollection> collectionLookup
	) {
		final String sourceEntityType = reflection.getReferencedEntityType();
		final EntitySchemaContract sourceSchema = schemas.get(sourceEntityType);
		final EntityCollection sourceCollection = collectionLookup.apply(sourceEntityType);
		if (sourceSchema == null || sourceCollection == null) {
			return;
		}
		final ReferenceSchemaContract source = sourceSchema.getReferences().get(reflection.getReflectedReferenceName());
		if (!(source instanceof ReflectedReferenceSchemaContract reflectedSource)) {
			return;
		}
		final String originalEntityType = reflectedSource.getReferencedEntityType();
		final EntityCollection originalCollection = collectionLookup.apply(originalEntityType);
		if (originalCollection == null) {
			return;
		}
		final String originalReferenceName = reflectedSource.getReflectedReferenceName();
		final ReflectionChainKey key = new ReflectionChainKey(
			outerCollectionKey, sourceCollection.getEntityTypePrimaryKey(), source.getName(),
			originalCollection.getEntityTypePrimaryKey(), originalReferenceName
		);
		chains.computeIfAbsent(key, ignored -> new ReflectedReferenceChain(
			outerEntityType, new QualifiedReferenceName(sourceEntityType, source.getName()),
			new QualifiedReferenceName(originalEntityType, originalReferenceName), CollectionUtils.createHashSet(1)
		)).outerNames().add(reflection.getName());
	}

	/**
	 * Refuses growth in the number of outer reflections following the same chain. Existing outer names may change
	 * while their count stays the same. When several chains grow, the refusal names the first by the outer
	 * reflection's qualified name, so the message does not depend on the iteration order of the chain map.
	 *
	 * @param current the chains in the proposed schema and the outer names for each chain
	 * @param previous the chains and outer names in the schema the update builds on
	 * @throws InvalidSchemaMutationException when a chain has more outer reflections than in `previous`
	 */
	static void refuseNewChains(
		@Nonnull ReflectionChains current,
		@Nonnull ReflectionChains previous
	) {
		// the chain map iterates in no stable order, so when several chains grow the refusal names the first by name
		QualifiedReferenceName refusedOuter = null;
		ReflectedReferenceChain refusedChain = null;
		for (final Entry<ReflectionChainKey, ReflectedReferenceChain> entry : current.chains.entrySet()) {
			final ReflectedReferenceChain chain = entry.getValue();
			final Set<String> outerNames = chain.outerNames();
			final ReflectedReferenceChain previousChain = previous.chains.get(entry.getKey());
			final Set<String> previousNames = previousChain == null ? Set.of() : previousChain.outerNames();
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
		@Nonnull ReflectedReferenceChain chain,
		@Nonnull QualifiedReferenceName otherOuter,
		@Nonnull ReflectedReferenceChain otherChain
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
		/** Chains grouped by stable collection keys and the names of the source links. */
		private final Map<ReflectionChainKey, ReflectedReferenceChain> chains;

		/**
		 * Holds the result of a scan for comparison with another schema.
		 *
		 * @param chains the chains and outer names collected from the schema
		 */
		private ReflectionChains(@Nonnull Map<ReflectionChainKey, ReflectedReferenceChain> chains) {
			this.chains = chains;
		}
	}

	/**
	 * Identifies a chain independently of the collection names and the outer reference's name.
	 *
	 * @param outerCollectionKey the collection holding the outer reflection
	 * @param sourceCollectionKey the collection holding the immediate source
	 * @param sourceReferenceName the name of the immediate source
	 * @param originalCollectionKey the collection holding the source reflected by the immediate source
	 * @param originalReferenceName the name of that original reference
	 */
	private record ReflectionChainKey(
		int outerCollectionKey,
		int sourceCollectionKey,
		@Nonnull String sourceReferenceName,
		int originalCollectionKey,
		@Nonnull String originalReferenceName
	) {}

	/**
	 * Holds the display names for a chain and the outer references that follow it.
	 *
	 * @param outerEntityType the collection holding the outer reflection
	 * @param source the immediate source of the outer reflection
	 * @param original the source reflected by the immediate source
	 * @param outerNames the outer reference names that share the same chain
	 */
	private record ReflectedReferenceChain(
		@Nonnull String outerEntityType,
		@Nonnull QualifiedReferenceName source,
		@Nonnull QualifiedReferenceName original,
		@Nonnull Set<String> outerNames
	) {}

	/**
	 * A reference and its owner. Either name can contain a dot, so the two components are kept separately.
	 *
	 * @param entityType the collection holding the reference
	 * @param referenceName the name of the reference in that collection
	 */
	private record QualifiedReferenceName(@Nonnull String entityType, @Nonnull String referenceName)
		implements Comparable<QualifiedReferenceName> {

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
