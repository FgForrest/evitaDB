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
import io.evitadb.dataType.map.LazyHashMap;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.function.Predicate;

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
	 * Groups outer reflection names by the links they follow. Reading declarations sees source replacements
	 * even when a cached binding still points at the previous source. Collection membership filters stale
	 * schema-index entries during rename and replacement, so a chain is reported only when the collections of its
	 * outer reflection, its source and its original all exist.
	 *
	 * @param schemas the graph of reference declarations at one point in the update
	 * @param collectionExists checks collection membership at the same point in the update
	 * @return the reflection chains and their outer names for later comparison
	 */
	@Nonnull
	static ReflectionChains collect(
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Predicate<String> collectionExists
	) {
		final Map<ReflectedReferenceChain, Set<String>> chains = new LazyHashMap<>(2);
		for (final EntitySchemaContract owner : schemas.values()) {
			if (!collectionExists.test(owner.getName())) {
				continue;
			}
			for (final ReferenceSchemaContract reference : owner.getReferences().values()) {
				if (reference instanceof ReflectedReferenceSchemaContract reflection) {
					final ReflectedReferenceChain chain =
						reflectionChainOf(owner.getName(), reflection, schemas, collectionExists);
					if (chain != null) {
						chains.computeIfAbsent(chain, key -> CollectionUtils.createHashSet(1))
							.add(reflection.getName());
					}
				}
			}
		}
		return chains.isEmpty() ? EMPTY : new ReflectionChains(Map.copyOf(chains));
	}

	/**
	 * Returns the chain a reflection follows when its source is itself a reflected reference.
	 *
	 * @param ownerEntityType the collection holding the reflection
	 * @param reflection the reflection that may be the outer link of a chain
	 * @param schemas the graph of reference declarations at one point in the update
	 * @param collectionExists checks collection membership at the same point in the update
	 * @return the chain, or `null` when the source is not a reflected reference or a collection on the way is absent
	 */
	@Nullable
	private static ReflectedReferenceChain reflectionChainOf(
		@Nonnull String ownerEntityType,
		@Nonnull ReflectedReferenceSchemaContract reflection,
		@Nonnull Map<String, EntitySchemaContract> schemas,
		@Nonnull Predicate<String> collectionExists
	) {
		final String sourceEntityType = reflection.getReferencedEntityType();
		final EntitySchemaContract sourceOwner = schemas.get(sourceEntityType);
		if (sourceOwner == null || !collectionExists.test(sourceEntityType)) {
			return null;
		}
		final ReferenceSchemaContract source = sourceOwner.getReferences().get(reflection.getReflectedReferenceName());
		if (!(source instanceof ReflectedReferenceSchemaContract reflectedSource) ||
			!collectionExists.test(reflectedSource.getReferencedEntityType())) {
			return null;
		}
		return new ReflectedReferenceChain(
			ownerEntityType,
			new QualifiedReferenceName(sourceEntityType, reflectedSource.getName()),
			new QualifiedReferenceName(
				reflectedSource.getReferencedEntityType(), reflectedSource.getReflectedReferenceName()
			)
		);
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
		for (final Entry<ReflectedReferenceChain, Set<String>> entry : current.chains.entrySet()) {
			final ReflectedReferenceChain chain = entry.getKey();
			final Set<String> outerNames = entry.getValue();
			final Set<String> previousNames = previous.chains.getOrDefault(chain, Set.of());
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
		private final Map<ReflectedReferenceChain, Set<String>> chains;

		/**
		 * Holds the result of a scan for comparison with another schema.
		 *
		 * @param chains the chains and outer names collected from the schema
		 */
		private ReflectionChains(@Nonnull Map<ReflectedReferenceChain, Set<String>> chains) {
			this.chains = chains;
		}
	}

	/**
	 * Identifies consecutive reflection links independently of their outer reflection's own name.
	 *
	 * @param outerEntityType the collection holding the outer reflection
	 * @param source the immediate source of the outer reflection
	 * @param original the source reflected by the immediate source
	 */
	private record ReflectedReferenceChain(
		@Nonnull String outerEntityType,
		@Nonnull QualifiedReferenceName source,
		@Nonnull QualifiedReferenceName original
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
