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

package io.evitadb.api.requestResponse.data.structure;


import io.evitadb.annotation.Internal;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException.Operation;
import io.evitadb.api.exception.ReferenceNotFoundException;
import io.evitadb.api.query.filter.FacetHaving;
import io.evitadb.api.requestResponse.chunk.ChunkTransformer;
import io.evitadb.api.requestResponse.chunk.NoTransformer;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferencesContract;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.FacetStatistics;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.PlainChunk;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.EqualsAndHashCode;

import javax.annotation.Nonnull;
import javax.annotation.concurrent.Immutable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serial;
import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;

/**
 * References refer to other entities (of same or different entity type).
 * Allows entity filtering (but not sorting) of the entities by using {@link FacetHaving} query
 * and statistics computation if when {@link FacetStatistics} requirement is used. Reference
 * is uniquely represented by int positive number (max. 2^63-1) and {@link Serializable} entity type and can be
 * part of multiple reference groups, that are also represented by int and {@link Serializable} entity type.
 *
 * Reference id in one entity is unique and belongs to single reference group id. Among multiple entities reference may be part
 * of different reference groups. Referenced entity type may represent type of another Evita entity or may refer
 * to anything unknown to Evita that posses unique int key and is maintained by external systems (fe. tag assignment,
 * group assignment, category assignment, stock assignment and so on). Not all these data needs to be present in
 * Evita.
 *
 * References may carry additional key-value data linked to this entity relation (fe. item count present on certain stock).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@EqualsAndHashCode(of = "referenceCollection")
@Immutable
@ThreadSafe
public class References implements ReferencesContract {
	@Serial private static final long serialVersionUID = -148670616615520545L;
	/**
	 * Default implementation of the chunk transformer that simply wraps the input list into a one page facade.
	 */
	public static final ChunkTransformerAccessor DEFAULT_CHUNK_TRANSFORMER =
		referenceName -> NoTransformer.INSTANCE;
	/**
	 * Empty references array to avoid unnecessary allocations.
	 */
	public static final Reference[] EMPTY_REFERENCES = new Reference[0];
	/**
	 * Internal reference constant used for recognition of duplicate references.
	 */
	static final ReferenceContract DUPLICATE_REFERENCE = createThrowingStub();
	/**
	 * Definition of the entity schema.
	 */
	final EntitySchemaContract entitySchema;
	/**
	 * Contains initial array of references as they were fetched from the storage (only for internal purposes to avoid
	 * unnecessary copying).
	 */
	private final ReferenceContract[] initialReferences;
	/**
	 * Contains all references of the entity.
	 */
	private final Collection<ReferenceContract> referenceCollection;
	/**
	 * Indexes a single row or a duplicate marker for each target.
	 * @see ReferenceContract
	 */
	private final Map<ReferenceKey, ReferenceContract> references;
	/**
	 * Indexes targets with several live rows, regardless of the declared cardinality.
	 * @see ReferenceContract
	 */
	private final Map<ReferenceKey, List<ReferenceContract>> duplicateReferences;
	/**
	 * Contains set of all {@link ReferenceSchemaContract#getName()} defined in entity {@link EntitySchemaContract}.
	 */
	private final Set<String> referencesDefined;
	/**
	 * Contains map of all references by their name. This map is used for fast lookup of the references by their name
	 * and is initialized lazily on first request.
	 */
	private Map<String, DataChunk<ReferenceContract>> referencesByName;
	/**
	 * Contains transformer function that takes FULL list of references by their name and returns page that conforms
	 * to the evita request. The function is called lazily on first request for chunked data. The function should not
	 * trap entire evita request in its closure.
	 */
	private final ChunkTransformerAccessor referenceChunkTransformer;

	/**
	 * Creates the marker instance of {@link ReferenceContract} that stands in for a duplicate reference. It is only
	 * ever compared by identity, so a plain JDK proxy that throws on every contract method is all it needs to be.
	 *
	 * A generated (Byte Buddy) stub is deliberately not used here: this static initializer runs on every client that
	 * reads an entity, and Proxycian is an optional dependency of this module - required only by the custom-contract
	 * proxies - so a generated stub fails with {@link NoClassDefFoundError} on any classpath without it (the plain
	 * driver's transitive set and the all-in-one jar included) and, on the server, needs `java.lang` opened to
	 * Byte Buddy's reflective class injection.
	 */
	@Nonnull
	private static ReferenceContract createThrowingStub() {
		return (ReferenceContract) Proxy.newProxyInstance(
			ReferenceContract.class.getClassLoader(),
			new Class<?>[]{ReferenceContract.class},
			(proxy, method, args) -> {
				// the JDK proxy routes only `toString`, `hashCode` and `equals` of Object through the handler;
				// they keep identity semantics, everything declared on the contract must never be called
				if (method.getDeclaringClass() == Object.class) {
					switch (method.getName()) {
						case "toString":
							return "DUPLICATE_REFERENCE_MARKER";
						case "hashCode":
							return System.identityHashCode(proxy);
						case "equals":
							return proxy == args[0];
						default:
							throw new UnsupportedOperationException("Not supposed to be called: " + method.getName());
					}
				}
				throw new UnsupportedOperationException("Not supposed to be called: " + method.getName());
			}
		);
	}

	@Nonnull
	@Override
	public EntitySchemaContract getSchema() {
		return this.entitySchema;
	}

	public References(@Nonnull EntitySchemaContract schema) {
		this.entitySchema = schema;
		this.references = Map.of();
		this.initialReferences = EMPTY_REFERENCES;
		this.referenceCollection = List.of();
		this.duplicateReferences = Map.of();
		this.referencesDefined = Collections.emptySet();
		this.referenceChunkTransformer = DEFAULT_CHUNK_TRANSFORMER;
	}

	/**
	 * Builds a lookup that retains stored live duplicates under any cardinality so callers can address them by key.
	 *
	 * @param schema the entity schema
	 * @param references reference rows sorted by their full keys
	 * @param referencesDefined names available on the entity
	 * @param referenceChunkTransformer transformer for reference chunks
	 */
	public References(
		@Nonnull EntitySchemaContract schema,
		@Nonnull ReferenceContract[] references,
		@Nonnull Set<String> referencesDefined,
		@Nonnull ChunkTransformerAccessor referenceChunkTransformer
	) {
		this(schema, references, referencesDefined, referenceChunkTransformer, false);
	}

	/**
	 * Builds the reference lookup with optional duplicate validation for the initial builder.
	 *
	 * @param schema the entity schema
	 * @param references reference rows sorted by their full keys
	 * @param referencesDefined names available on the entity
	 * @param referenceChunkTransformer transformer for reference chunks
	 * @param verifyDuplicates whether to check duplicate constraints on local edits
	 * @throws ReferenceAllowsDuplicatesException when verification is enabled, live rows repeat a target
	 *                                            whose schema forbids duplicates, and cardinality evolution is disabled
	 */
	References(
		@Nonnull EntitySchemaContract schema,
		@Nonnull ReferenceContract[] references,
		@Nonnull Set<String> referencesDefined,
		@Nonnull ChunkTransformerAccessor referenceChunkTransformer,
		boolean verifyDuplicates
	) {
		this.entitySchema = schema;
		this.initialReferences = references;
		// this doesn't make copy of the original array, but is made unmodifiable to avoid external changes
		this.referenceCollection = Collections.unmodifiableCollection(Arrays.asList(references));
		// this quite ugly part is necessary so that we can properly handle references that allow duplicates
		// i.e. references with same ReferenceKey, that are distinguished only by their set of attributes
		Map<ReferenceKey, ReferenceContract> indexedReferences = references.length == 0 ? null : CollectionUtils.createHashMap(references.length);
		Map<ReferenceKey, List<ReferenceContract>> duplicatedIndexedReferences = null;

		final boolean checkDuplicates =
			verifyDuplicates && !schema.allows(EvolutionMode.UPDATING_REFERENCE_CARDINALITY);
		String validatedDuplicateReferenceName = null;
		ReferenceKey lastReferenceKey = null;
		for (final ReferenceContract reference : references) {
			final ReferenceKey referenceKey = reference.getReferenceKey();
			if (lastReferenceKey != null && lastReferenceKey.equalsInGeneral(referenceKey)) {
				if (reference.dropped()) {
					continue;
				}
				final ReferenceContract previous = indexedReferences.remove(lastReferenceKey);
				if (previous != null && previous != DUPLICATE_REFERENCE && previous.dropped()) {
					indexedReferences.put(referenceKey, reference);
					lastReferenceKey = referenceKey;
					continue;
				}
				final String referenceName = referenceKey.referenceName();
				if (checkDuplicates && !referenceName.equals(validatedDuplicateReferenceName)) {
					if (!schema.getReference(referenceName)
						.map(ReferenceSchemaContract::getCardinality)
						.map(Cardinality::allowsDuplicates)
						.orElse(false)) {
						throw new ReferenceAllowsDuplicatesException(referenceName, schema, Operation.CREATE);
					}
					validatedDuplicateReferenceName = referenceName;
				}
				if (duplicatedIndexedReferences == null) {
					duplicatedIndexedReferences = CollectionUtils.createHashMap(references.length);
				}
				final ReferenceKey genericKey = new ReferenceKey(
					referenceKey.referenceName(), referenceKey.primaryKey()
				);
				final List<ReferenceContract> duplicatedList;
				if (previous == DUPLICATE_REFERENCE) {
					duplicatedList = Objects.requireNonNull(duplicatedIndexedReferences.get(genericKey));
				} else if (previous != null) {
					duplicatedList = new ArrayList<>(2);
					duplicatedIndexedReferences.put(genericKey, duplicatedList);
					duplicatedList.add(previous);
				} else {
					duplicatedList = Objects.requireNonNull(duplicatedIndexedReferences.get(genericKey));
				}
				duplicatedList.add(reference);
				indexedReferences.put(genericKey, DUPLICATE_REFERENCE);
			} else {
				indexedReferences.putIfAbsent(referenceKey, reference);
			}

			lastReferenceKey = referenceKey;
		}

		this.references = indexedReferences == null ? Map.of() : Collections.unmodifiableMap(indexedReferences);
		if (duplicatedIndexedReferences == null) {
			this.duplicateReferences = Map.of();
		} else {
			// wrap lists first, then map
			for (Entry<ReferenceKey, List<ReferenceContract>> entry : duplicatedIndexedReferences.entrySet()) {
				entry.setValue(Collections.unmodifiableList(entry.getValue()));
			}
			this.duplicateReferences = Collections.unmodifiableMap(duplicatedIndexedReferences);
		}

		this.referencesDefined = referencesDefined;
		this.referenceChunkTransformer = referenceChunkTransformer;
	}

	/**
	 * Checks whether the stored references contain multiple rows for the target.
	 *
	 * @param referenceKey reference identifying the target
	 * @return whether the entity has more than one row for that target
	 */
	boolean hasDuplicateReferences(@Nonnull ReferenceKey referenceKey) {
		return this.duplicateReferences.containsKey(referenceKey);
	}

	/**
	 * This method returns original array of references without any safety checks or wrapping. It is meant to be used
	 * only internally to avoid unnecessary array copying.
	 *
	 * !!BEWARE!! - modifying the returned array will have impact on this instance! Caller is responsible for
	 * not breaking the immutability
	 *
	 * @return original references array
	 */
	@Nonnull
	public ReferenceContract[] getUnsafeReferencesArray() {
		return this.initialReferences;
	}

	@Override
	public boolean referencesAvailable() {
		return true;
	}

	@Override
	public boolean referencesAvailable(@Nonnull String referenceName) {
		return true;
	}

	@Nonnull
	@Override
	public Collection<ReferenceContract> getReferences() {
		return this.referenceCollection;
	}

	@Nonnull
	@Override
	public Set<String> getReferenceNames() {
		return this.referencesDefined;
	}

	@Nonnull
	@Override
	public Collection<ReferenceContract> getReferences(@Nonnull String referenceName) {
		return this.getReferenceChunk(referenceName).getData();
	}

	@Nonnull
	@Override
	public DataChunk<ReferenceContract> getReferenceChunk(@Nonnull String referenceName) throws ContextMissingException {
		checkReferenceNameAndCardinality(referenceName, true, true);
		if (this.referencesByName == null) {
			// here we never limit the references by input requirements
			// this is managed on the entity decorator level
			final HashMap<String, DataChunk<ReferenceContract>> chunksByName =
				CollectionUtils.createHashMap(this.referencesDefined.size());
			// the collection is ordered by reference key, so all references of one name arrive in a run -
			// carrying the current chunk across the run turns a map lookup per reference into one per name
			String currentName = null;
			List<ReferenceContract> currentData = null;
			for (ReferenceContract reference : this.referenceCollection) {
				final String thisName = reference.getReferenceKey().referenceName();
				//noinspection StringEquality
				if (currentData == null || (thisName != currentName && !thisName.equals(currentName))) {
					currentName = thisName;
					currentData = chunksByName
						.computeIfAbsent(thisName, it -> new PlainChunk<>(new ArrayList<>(2)))
						.getData();
				}
				currentData.add(reference);
			}
			this.referencesByName = chunksByName;
		}
		// `computeIfAbsent` evaluates its capturing lambda on every call, hit or miss, and this method runs
		// once per reference name per fetched entity - the hit path must not pay for the miss path
		final DataChunk<ReferenceContract> chunk = this.referencesByName.get(referenceName);
		if (chunk != null) {
			return chunk;
		}
		final DataChunk<ReferenceContract> emptyChunk = this.referenceChunkTransformer
			.apply(referenceName)
			.createChunk(Collections.emptyList());
		this.referencesByName.put(referenceName, emptyChunk);
		return emptyChunk;
	}

	@Nonnull
	@Override
	public Optional<ReferenceContract> getReference(@Nonnull String referenceName, int referencedEntityId) {
		checkReferenceNameAndCardinality(referenceName, false, true);
		final ReferenceKey referenceKey = new ReferenceKey(referenceName, referencedEntityId);
		final ReferenceContract reference = this.references.get(referenceKey);
		if (reference == References.DUPLICATE_REFERENCE) {
			throw new ReferenceAllowsDuplicatesException(referenceKey.referenceName(), this.entitySchema, Operation.READ);
		}
		return ofNullable(reference);
	}

	/**
	 * Returns reference contract without checking the existence in the schema.
	 * Part of the private API.
	 */
	@Nonnull
	public List<ReferenceContract> getReferencesWithoutSchemaCheck(
		@Nonnull ReferenceKey referenceKey
	) throws ContextMissingException, ReferenceNotFoundException {
		final ReferenceContract reference = this.references.get(referenceKey);
		return reference == References.DUPLICATE_REFERENCE ?
			this.duplicateReferences.get(referenceKey) :
			(reference == null ? Collections.emptyList() : Collections.singletonList(reference));
	}

	/**
	 * Returns reference contract without checking the existence in the schema.
	 * Part of the private API.
	 */
	@Nonnull
	public Optional<ReferenceContract> getReferenceWithoutSchemaCheck(@Nonnull ReferenceKey referenceKey) {
		final ReferenceContract reference = this.references.get(referenceKey);
		if (reference == References.DUPLICATE_REFERENCE) {
			if (referenceKey.isUnknownReference()) {
				throw new ReferenceAllowsDuplicatesException(referenceKey.referenceName(), this.entitySchema, Operation.READ);
			} else {
				// when this.references contains DUPLICATE_REFERENCE marker,
				// this.duplicateReferences must contain the actual references
				final List<ReferenceContract> duplicatedReferences = Objects.requireNonNull(this.duplicateReferences.get(referenceKey));
				for (ReferenceContract duplicatedReference : duplicatedReferences) {
					if (duplicatedReference.getReferenceKey().internalPrimaryKey() == referenceKey.internalPrimaryKey()) {
						return Optional.of(duplicatedReference);
					}
				}
				return empty();
			}
		} else if (referenceKey.isUnknownReference()) {
			return ofNullable(reference);
		} else {
			// we have to check the internal primary key
			return reference != null && reference.getReferenceKey().internalPrimaryKey() == referenceKey.internalPrimaryKey() ?
				Optional.of(reference) : empty();
		}
	}

	@Override
	@Nonnull
	public Optional<ReferenceContract> getReference(@Nonnull ReferenceKey referenceKey) {
		checkReferenceNameAndCardinality(referenceKey.referenceName(), false, referenceKey.isUnknownReference());
		return getReferenceWithoutSchemaCheck(referenceKey);
	}

	@Nonnull
	@Override
	public List<ReferenceContract> getReferences(
		@Nonnull String referenceName,
		int referencedEntityId
	) throws ContextMissingException, ReferenceNotFoundException {
		checkReferenceNameAndCardinality(referenceName, true, true);
		final ReferenceKey referenceKey = new ReferenceKey(referenceName, referencedEntityId);
		final ReferenceContract reference = this.references.get(referenceKey);
		return reference == References.DUPLICATE_REFERENCE ?
			this.duplicateReferences.get(referenceKey) :
			(reference == null ? Collections.emptyList() : Collections.singletonList(reference));
	}

	@Nonnull
	@Override
	public List<ReferenceContract> getReferences(
		@Nonnull ReferenceKey referenceKey
	) throws ContextMissingException, ReferenceNotFoundException {
		checkReferenceNameAndCardinality(referenceKey.referenceName(), true, referenceKey.isUnknownReference());
		final ReferenceContract reference = this.references.get(referenceKey);
		return reference == References.DUPLICATE_REFERENCE ?
			this.duplicateReferences.get(referenceKey) :
			(reference == null ? Collections.emptyList() : Collections.singletonList(reference));
	}

	/**
	 * Checks whether the reference is defined in the schema or is otherwise known.
	 */
	public void checkReferenceNameAndCardinality(@Nonnull String referenceName, boolean methodAllowsDuplicates, boolean internalPrimaryKeyUnknown) {
		final Optional<ReferenceSchemaContract> schemaDefined = this.entitySchema.getReference(referenceName);
		Assert.isTrue(
			// schema is either defined or can be added automatically
			schemaDefined.isPresent() ||
				(this.entitySchema.getEvolutionMode().contains(EvolutionMode.ADDING_REFERENCES) &&
					this.referencesDefined.contains(referenceName)),
			() -> new ReferenceNotFoundException(referenceName, this.entitySchema)
		);
		if (!methodAllowsDuplicates && internalPrimaryKeyUnknown) {
			Assert.isTrue(
				// schema must not allow duplicates
				!schemaDefined.map(it -> it.getCardinality().allowsDuplicates()).orElse(false),
				() -> new ReferenceAllowsDuplicatesException(referenceName, this.entitySchema, Operation.READ)
			);
		}
	}

	/**
	 * Returns the accessor that wraps a reference list into the chunk shape the query asked for.
	 */
	@Internal("read getReferenceChunk(String) - it applies this transformer for you")
	@Nonnull
	public ChunkTransformerAccessor getReferenceChunkTransformer() {
		return this.referenceChunkTransformer;
	}

	/**
	 * Returns stream of all references that are not marked as duplicates.
	 * @return stream of references
	 */
	@Nonnull
	public Stream<ReferenceContract> getNonDuplicatedReferences(@Nonnull String referenceName) {
		return this.references.values()
			.stream()
			.filter(it -> it != DUPLICATE_REFERENCE)
			.filter(it -> it.getReferenceKey().referenceName().equals(referenceName));
	}

	/**
	 * Returns stream of all references that are marked as duplicates.
	 *
	 * @return stream of references
	 */
	@Nonnull
	public Stream<List<ReferenceContract>> getDuplicatedReferences(@Nonnull String referenceName) {
		return this.duplicateReferences.entrySet()
			.stream()
			.filter(it -> it.getKey().referenceName().equals(referenceName))
			.map(Entry::getValue);
	}

	/**
	 * This interface provides access to chunk transformers for particular reference name. The implementations are
	 * not ought to check the existence of reference in the schema and simply fall back to {@link NoTransformer}
	 * implementation if necessary, but they must never return NULL.
	 */
	public interface ChunkTransformerAccessor {

		/**
		 * Returns chunk transformer for the given reference name.
		 *
		 * @param referenceName name of the reference
		 * @return chunk transformer for the given reference name, never NULL
		 */
		@Nonnull
		ChunkTransformer apply(@Nonnull String referenceName);

	}

}
