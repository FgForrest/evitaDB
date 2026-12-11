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

package io.evitadb.index.mutation.storagePart;

import com.carrotsearch.hppc.IntHashSet;
import com.carrotsearch.hppc.cursors.IntCursor;
import io.evitadb.api.exception.AmbiguousPriceException;
import io.evitadb.api.exception.EntityMissingException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.MandatoryAssociatedDataNotProvidedException;
import io.evitadb.api.exception.MandatoryAttributesNotProvidedException;
import io.evitadb.api.exception.MandatoryAttributesNotProvidedException.MissingReferenceAttribute;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException.CardinalityViolation;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataKey;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataValue;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.AssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.ParentMutation;
import io.evitadb.api.requestResponse.data.mutation.price.PriceMutation;
import io.evitadb.api.requestResponse.data.mutation.price.SetPriceInnerRecordHandlingMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKeyWithAttributeKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.data.structure.PriceAmbiguityVerifier;
import io.evitadb.api.requestResponse.data.structure.Prices;
import io.evitadb.api.requestResponse.data.structure.Reference;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.AssociatedDataSchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.RepresentativeAttributeDefinition;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.buffer.DataStoreReader;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.WarmUpSavepoint;
import io.evitadb.core.transaction.stage.mutation.ServerEntityUpsertMutation;
import io.evitadb.dataType.Predecessor;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.map.LazyHashMap;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.IntObjPredicate;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencePartitions;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.spi.store.catalog.persistence.ReferenceDecodeCoverageContext;
import io.evitadb.spi.store.catalog.persistence.accessor.EntityStoragePartAccessor;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.AssociatedDataStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.AssociatedDataStoragePart.EntityAssociatedDataKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.AttributesStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.AttributesStoragePart.EntityAttributesSetKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.EntityBodyStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.EntityBodyStoragePart.LocaleModificationResult;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.EntityStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.PricesStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart.MissingReferenceBehavior;
import io.evitadb.spi.store.catalog.shared.model.PriceWithInternalIds;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.NumberUtils;
import lombok.Getter;
import lombok.Setter;
import io.evitadb.roaringbitmap.PeekableIntIterator;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.io.Serializable;
import java.util.*;
import java.util.Map.Entry;
import java.util.PrimitiveIterator.OfInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.index.bitmap.RoaringBitmapBackedBitmap.getRoaringBitmap;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * evitaDB organizes entity data in storage in following way:
 *
 * - basic entity data, set of locales, set of associated data keys is stored in {@link EntityBodyStoragePart}
 * - attributes are divided into several groups and stored in multiple {@link AttributesStoragePart}
 * - global attributes (i.e. language agnostic)
 * - localized attributes (i.e. tied to specific {@link Locale})
 * - associated data are stored one by one using {@link AssociatedDataStoragePart}
 * - prices are all stored in single container {@link PricesStoragePart} - even if they can be requested
 * price list by price list
 * - references are all stored in single container {@link ReferencesStoragePart} - even if they can be requested
 * by different entity types
 *
 * Containers are modified separately and updated only when really changes. When reading containers - only minimal set
 * of containers that fulfills the requested query is really read from the storage.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@NotThreadSafe
public final class ContainerizedLocalMutationExecutor
	implements ConsistencyCheckingLocalMutationExecutor,
	WritableEntityStorageContainerAccessor, EntityStoragePartAccessor {
	private static final String ERROR_SAME_KEY_EXPECTED = "Expected same primary key here!";
	private static final LocaleWithScope[] EMPTY_LOCALE_WITH_SCOPES = new LocaleWithScope[0];
	/**
	 * Represents the catalog version the storage container accessor is related to.
	 */
	private final long catalogVersion;
	/**
	 * Contains CURRENT storage buffer that traps transactional and intermediate volatile data.
	 */
	@Nonnull private final DataStoreReader dataStoreReader;
	@Nonnull
	private final EntityExistence requiresExisting;
	private final int entityPrimaryKey;
	@Nonnull
	private final String entityType;
	@Nonnull private final Supplier<CatalogSchema> catalogSchemaAccessor;
	@Nonnull private final Supplier<EntitySchema> schemaAccessor;
	@Nonnull private final Function<String, DataStoreReader> dataStoreReaderAccessor;
	/**
	 * Finds the executors of other entities mutated within the same root mutation, whose applied state the data store
	 * readers cannot see yet - every read of another entity's storage part asks it first.
	 */
	@Nonnull private final InFlightEntityAccessorLookup inFlightAccessorLookup;
	@Nonnull private final IntSupplier priceInternalIdSupplier;
	@Getter private final boolean entityRemovedEntirely;
	private final DataStoreMemoryBuffer dataStoreUpdater;
	@Getter @Setter private boolean trapChanges;
	private Scope initialEntityScope;
	/**
	 * Whether the prepared upsert addresses an existing entity and requests a different scope.
	 */
	private boolean changingExistingEntityScope;
	/**
	 * Scope and removal propagation belongs to the entity transition and runs once across all batches. Set by
	 * the first {@link #popImplicitMutations(List, EnumSet)} that propagates a scope change or a full removal; after
	 * it, the further batches of this executor skip both propagations, and their finish phase does not load the
	 * reference container for the scope change again.
	 */
	private boolean scopeOrRemovalPropagated;
	private EntityBodyStoragePart entityContainer;
	private PricesStoragePart pricesContainer;
	private ReferencesStoragePart initialReferencesStorageContainer;
	private ReferencesStoragePart referencesStorageContainer;
	private AttributesStoragePart globalAttributesStorageContainer;
	private Map<Locale, AttributesStoragePart> languageSpecificAttributesContainer;
	private Map<AssociatedDataKey, AssociatedDataStoragePart> associatedDataContainers;
	private Map<PriceKey, Integer> assignedInternalPriceIdIndex;
	/**
	 * Keys of the prices this mutation set added, revived, or moved to another validity or inner record - the only
	 * prices that can make the entity's prices ambiguous. Each upsert is judged against the price the previous
	 * mutation of the set left, so a price removed and set again unchanged within the set counts as revived. A price
	 * moved more than once is named more than once, which the check tolerates. `null` until the first such price; an
	 * entity whose prices were not touched pays nothing in {@link #verifyConsistency()}.
	 */
	@Nullable private List<PriceKey> touchedPriceKeys;
	/**
	 * Targets of duplicate-allowing references written by this upsert, including its implicit local mutations.
	 */
	@Nullable private Map<String, IntHashSet> touchedDuplicateReferenceTargets;
	/**
	 * True when a mutation of this set changed the price inner record handling of the entity from the one the previous
	 * mutation left - which changes the group every price competes in and so touches all of them. It stays set even
	 * when a later mutation of the set restores the original handling.
	 */
	private boolean priceInnerRecordHandlingChanged;
	private ReferenceKeyManager referenceKeyManager;
	@Nullable private Map<Locale, EnumSet<LocaleScope>> addedLocales;
	@Nullable private Map<Locale, EnumSet<LocaleScope>> removedLocales;
	@Getter private int localesIdentityHash;
	/**
	 * Set by the first {@link #applyMutation(LocalMutation)}: from then on the held parts may carry this executor's
	 * changes, so {@link #journalPartsHeldBeforeSavepoint()} would journal them as their pre-image.
	 */
	private boolean mutationApplied;

	/**
	 * Lazily instantiates and returns the reference key manager. This avoids allocating the manager
	 * when there are no reference-related mutations.
	 *
	 * @return the reference key manager instance
	 */
	@Nonnull
	private ReferenceKeyManager getReferenceKeyManager() {
		if (this.referenceKeyManager == null) {
			this.referenceKeyManager = new ReferenceKeyManager();
		}
		return this.referenceKeyManager;
	}

	/**
	 * Retrieves all attribute keys specified in the passed {@link AttributesStoragePart}.
	 */
	@Nonnull
	private static Set<AttributeKey> collectAttributeKeys(@Nullable AttributesStoragePart storagePart) {
		if (storagePart == null) {
			return Collections.emptySet();
		}
		final AttributeValue[] attributes = storagePart.getAttributes();
		if (attributes.length == 0) {
			return Collections.emptySet();
		}
		// allocation-optimized loop (avoids Optional + stream pipeline on this hot mutation path);
		// pre-sized for the worst case where every attribute exists
		final Set<AttributeKey> result = CollectionUtils.createHashSet(attributes.length);
		for (final AttributeValue attribute : attributes) {
			if (attribute.exists()) {
				result.add(attribute.key());
			}
		}
		return result;
	}

	/**
	 * Processes reference attributes with default values. For every mandatory / default-valued attribute declared by
	 * the reference schema this checks - via an allocation-free membership probe on the reference itself
	 * ({@link Reference#isAttributeValuePresentAndExists(AttributeKey)}) - whether the corresponding value is already
	 * present; if not, the handler is invoked to either register the missing mandatory attribute or emit the
	 * default-value mutation. Probing the (usually few) schema attributes directly avoids materializing the full key
	 * set of the reference (a HashSet per reference) on this hot mutation path.
	 *
	 * @param referenceSchema         The reference schema, expected to be non-null.
	 * @param entityLocales           The set of locales applicable to the entity, expected to be non-null.
	 * @param reference               The reference whose existing attribute values are probed, expected to be non-null.
	 * @param missingAttributeHandler The handler for missing attributes, expected to be non-null.
	 */
	private static void processReferenceAttributesWithDefaultValue(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull Set<Locale> entityLocales,
		@Nonnull Reference reference,
		@Nonnull MissingAttributeHandler missingAttributeHandler
	) {
		for (final AttributeSchemaContract attributeSchema : referenceSchema.getNonNullableOrDefaultValueAttributes().values()) {
			final Serializable defaultValue = attributeSchema.getDefaultValue();
			final boolean nullable = attributeSchema.isNullable();
			if (attributeSchema.isLocalized()) {
				for (final Locale locale : entityLocales) {
					// canonical key shared by the schema - it is only compared and looked up here
					final AttributeKey attributeKey = attributeSchema.getAttributeKey(locale);
					if (!reference.isAttributeValuePresentAndExists(attributeKey)) {
						missingAttributeHandler.accept(defaultValue, nullable, attributeKey);
					}
				}
			} else {
				final AttributeKey attributeKey = attributeSchema.getAttributeKey();
				if (!reference.isAttributeValuePresentAndExists(attributeKey)) {
					missingAttributeHandler.accept(defaultValue, nullable, attributeKey);
				}
			}
		}
	}

	/**
	 * Converts the given {@link AttributeMutation} to its inverted type if applicable.
	 *
	 * @param attributeMutation the attribute mutation to be inverted, should not be null
	 * @return a new {@link AttributeMutation} with inverted type if applicable, otherwise returns the original mutation,
	 * never null
	 */
	@Nonnull
	private static AttributeMutation toInvertedTypeAttributeMutation(@Nonnull AttributeMutation attributeMutation) {
		if (attributeMutation instanceof UpsertAttributeMutation upsertAttributeMutation) {
			final Serializable attributeValue = upsertAttributeMutation.getAttributeValue();
			if (attributeValue instanceof Predecessor(int predecessorPk)) {
				return new UpsertAttributeMutation(
					upsertAttributeMutation.getAttributeKey(),
					new ReferencedEntityPredecessor(predecessorPk)
				);
			} else if (attributeValue instanceof ReferencedEntityPredecessor(int predecessorPk)) {
				return new UpsertAttributeMutation(
					upsertAttributeMutation.getAttributeKey(),
					new Predecessor(predecessorPk)
				);
			} else {
				return attributeMutation;
			}
		} else {
			return attributeMutation;
		}
	}

	/**
	 * Creates and registers insert reference mutation for all references in external entities that are primary
	 * references to the entity being created and that do not yet have reflected reference to this entity.
	 * This can be particularly demanding, because we need to fetch external entities reference storage container
	 * content to read internal primary keys of those entities.
	 * On a scope change, a reflection explicitly removed by the current upsert is skipped because its primary
	 * counterpart is about to be removed as well, and a self-reference whose group lost a row in the upsert is left to
	 * the outgoing pass, which resolves its surviving rows from the in-flight references.
	 *
	 * @param entityPrimaryKey           the primary key of the entity to which the references should point
	 * @param scope                      the scope this entity lives in (or is being moved to)
	 * @param catalogSchema              the catalog schema used to resolve the counterpart reference schema
	 * @param referenceSchema            the reference schema, must not be {@code null}
	 * @param referencesStorageContainer the references storage container if exists
	 * @param dataStoreReader            reader of partitions containing primary references on the referenced collection
	 * @param mutationCollector          the mutation collector, must not be {@code null}
	 * @param eachReferenceConsumer      consumer that is invoked with each created reference
	 */
	private void createAndRegisterReferencePropagationMutation(
		int entityPrimaryKey,
		@Nonnull Scope scope,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull ReflectedReferenceSchema referenceSchema,
		@Nullable ReferencesStoragePart referencesStorageContainer,
		@Nonnull DataStoreReader dataStoreReader,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull BiConsumer<List<ReferenceKey>, DataStoreReader> eachReferenceConsumer
	) {
		// resolve the counterpart (primary) reference schema in the referenced collection - the visibility rule is
		// evaluated on both schemas for every scope the primary holders may live in
		final Optional<ReferenceSchemaContract> counterpartSchemaRef = catalogSchema
			.getEntitySchema(referenceSchema.getReferencedEntityType())
			.flatMap(it -> it.getReference(referenceSchema.getReflectedReferenceName()));

		// we need to access partitions in target entity collection, because we need to retrieve partitions with
		// primary references; the primary holders may live in any scope, so all scopes where the relation is
		// maintained for this entity's scope are searched - always through the target collection's data store
		// reader, which layers the partitions created earlier in the same transaction over the committed ones
		final List<ReferencePartition> partitions;
		if (counterpartSchemaRef.isEmpty()) {
			partitions = Collections.emptyList();
		} else {
			final ReferenceSchemaContract counterpartSchema = counterpartSchemaRef.get();
			partitions = new ArrayList<>(4);
			for (Scope counterpartScope : Scope.values()) {
				if (isRelationMaintained(referenceSchema, counterpartSchema, scope, counterpartScope)) {
					// the reflected reference's cardinality decides the lookup
					// only the owners and the keys of the partitions are read
					Collections.addAll(
						partitions,
						ReferencePartitions.resolveOfTargetForOwnerRead(
							dataStoreReader, counterpartScope,
							referenceSchema.getReflectedReferenceName(),
							referenceSchema.getCardinality().allowsDuplicates(),
							this.entityPrimaryKey
						)
					);
				}
			}
		}

		for (ReferencePartition partitionWithPrimaryReferences : partitions) {
			// for each such entity create internal (reflected) reference to it (if it doesn't exist)
			final Bitmap referencingEntities = partitionWithPrimaryReferences.getAllPrimaryKeys();
			final DataStoreReader targetDataStoreReader = ofNullable(
				this.dataStoreReaderAccessor.apply(referenceSchema.getReferencedEntityType()))
				.orElseThrow(
					() -> new GenericEvitaInternalError(
						"Data store reader for entity `" + referenceSchema.getReferencedEntityType() +
							"` unexpectedly not found!"
					)
				);
			final RepresentativeReferenceKey rrk = partitionWithPrimaryReferences.getRepresentativeReferenceKey();
			final List<ReferenceKey> referenceKeys = new ArrayList<>(referencingEntities.size());
			final OfInt it = referencingEntities.iterator();
			while (it.hasNext()) {
				final int epk = it.nextInt();
				final ReferenceKey primaryKey = new ReferenceKey(
					referenceSchema.getReflectedReferenceName(), entityPrimaryKey
				);
				if (this.changingExistingEntityScope &&
					isSelfCounterpart(epk, entityPrimaryKey, referenceSchema.getReferencedEntityType()) &&
					getReferenceKeyManager().hasScopeRetirementInGroup(primaryKey)) {
					// The outgoing pass resolves every surviving row of this self-reference from the in-flight part.
					continue;
				}
				final ReferenceKey primaryRefKeyWithInternalPk = findPrimaryReferenceKeyOrThrow(
					referenceSchema, targetDataStoreReader, epk, primaryKey, rrk.representativeAttributeValues()
				);
				if (this.changingExistingEntityScope &&
					getReferenceKeyManager().isCounterpartRemovalPending(
						referenceSchema.getReferencedEntityType(), epk, primaryRefKeyWithInternalPk
					)) {
					continue;
				}
				final ReferenceKey insertedRefKey = new ReferenceKey(
					referenceSchema.getName(), epk, primaryRefKeyWithInternalPk.internalPrimaryKey()
				);
				if (isReflectionInsertionNeeded(referencesStorageContainer, insertedRefKey)) {
					mutationCollector.addLocalMutation(new InsertReferenceMutation(insertedRefKey));
					referenceKeys.add(insertedRefKey);
				}
			}

			if (!referenceKeys.isEmpty()) {
				eachReferenceConsumer.accept(referenceKeys, dataStoreReader);
			}
		}
	}

	/**
	 * Reads an entity's references from the storage with every narrowing explicitly switched off.
	 *
	 * The write path may only ever see an entity's WHOLE reference set. It decomposes a removal into one mutation
	 * per reference the part reports, and it rewrites the part in place - so a part that was decoded under a
	 * narrowing would drop the references nobody decoded, leaving their reflected counterparts dangling with no
	 * guard firing anywhere near the damage.
	 *
	 * The coverage is bound to NULL here rather than merely assumed to be NULL, because it lives in a thread local
	 * that a read further up the stack may still own. Every read of a {@link ReferencesStoragePart} *in this class*
	 * goes through this method for that reason; adding one that calls `fetch` directly reopens the hole.
	 *
	 * The same obligation holds at the read sites this helper cannot reach, and is met at each of them instead:
	 * `ReferencedEntityAttributeValueProvider#getAttributeValues` and
	 * `ReferenceAttributeDeltaResolver#getInitialAttributeValue`. The rule they all follow is the same: a consumer
	 * that needs an entity's whole reference set BINDS the unrestricted coverage; it never assumes the thread
	 * carries none.
	 *
	 * @param dataStoreReader    reader to fetch the part from
	 * @param entityPrimaryKey   primary key of the entity whose references are read
	 * @return the complete references part, or NULL when the entity has none stored
	 */
	@Nullable
	private ReferencesStoragePart fetchCompleteReferences(
		@Nonnull DataStoreReader dataStoreReader,
		int entityPrimaryKey
	) {
		return ReferenceDecodeCoverageContext.executeWithCoverage(
			null,
			() -> dataStoreReader.fetch(
				this.catalogVersion, entityPrimaryKey, ReferencesStoragePart.class
			)
		);
	}

	/**
	 * Finds the primary reference key associated with the given {@code representativeReferenceKey}.
	 * Validates that the reference has a known internal primary key and is present in the reference storage.
	 *
	 * @param referenceSchema The schema defining the structure of the reference.
	 * @param dataStoreReader The data store reader instance to fetch reference storage part data.
	 * @param entityPrimaryKey The primary key of the entity to which the reference belongs.
	 * @param referenceKey The generic reference key whose associated primary reference key is to be found.
	 * @param representativeAttributeValues The representative attribute values used to identifythe reference uniquely.
	 * @return The primary reference key with a known internal primary key.
	 * @throws EntityMissingException If the reference storage part is not found for the given entity primary key.
	 * @throws AssertionError If the primary reference key does not have a known internal primary key.
	 */
	@Nonnull
	private ReferenceKey findPrimaryReferenceKeyOrThrow(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull DataStoreReader dataStoreReader,
		int entityPrimaryKey,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Serializable[] representativeAttributeValues
	) {
		final ReferencesStoragePart otherReferenceStoragePart = fetchCompleteReferences(
			dataStoreReader, entityPrimaryKey
		);
		Assert.notNull(
			otherReferenceStoragePart,
			() -> new EntityMissingException(
				referenceSchema.getReferencedEntityType(),
				new int[] {entityPrimaryKey},
				"The reference storage part isn't found, but there is a reference in the index!"
			)
		);
		final ReferenceKey primaryRefKeyWithInternalPk = otherReferenceStoragePart
			.findReferenceOrThrowException(
				referenceSchema,
				referenceKey,
				representativeAttributeValues
			)
			.getReferenceKey();

		Assert.isPremiseValid(
			primaryRefKeyWithInternalPk.isKnownInternalPrimaryKey(),
			"The primary reference must have known an internal primary key!"
		);

		return primaryRefKeyWithInternalPk;
	}

	/**
	 * Finds the primary reference key associated with the given {@code genericReferenceKey}.
	 * Validates that the reference has a known internal primary key and is present in the reference storage.
	 *
	 * @param dataStoreReader The data store reader instance to fetch reference storage part data.
	 * @param entityPrimaryKey The primary key of the entity to which the reference belongs.
	 * @param genericReferenceKey The generic reference key whose associated primary reference key is to be found.
	 * @param defaultValueProvider The function that provides a default value if the reference or reference storage part
	 *                             is not found - must never return null value.
	 * @return The primary reference key with a known internal primary key or empty value
	 */
	@Nonnull
	private ReferenceKey findPrimaryReferenceKey(
		@Nonnull DataStoreReader dataStoreReader,
		int entityPrimaryKey,
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull ReferenceKey genericReferenceKey,
		@Nonnull Serializable[] representativeAttributeValues,
		@Nonnull Function<ReferencesStoragePart, ReferenceKey> defaultValueProvider
	) {
		final Optional<ReferencesStoragePart> otherReferenceStoragePart = ofNullable(
			fetchCompleteReferences(dataStoreReader, entityPrimaryKey)
		);
		final ReferenceKey primaryRefKeyWithInternalPk = otherReferenceStoragePart
			.flatMap(
				it -> it.findReference(
					referenceSchema, genericReferenceKey, representativeAttributeValues
				)
			)
			.map(ReferenceContract::getReferenceKey)
			.orElseGet(
				() -> otherReferenceStoragePart
					.map(defaultValueProvider)
					.orElseGet(() -> defaultValueProvider.apply(null))
			);

		Assert.isPremiseValid(
			primaryRefKeyWithInternalPk.isKnownInternalPrimaryKey(),
			"The primary reference must have known an internal primary key!"
		);

		return primaryRefKeyWithInternalPk;
	}

	/**
	 * Generates missing references for entities by verifying the existence of referenced entities
	 * and creating the necessary references if they are absent. This method ensures that the
	 * entities conform to the expected reference structure within the schema.
	 *
	 * When the batch changes the scope of the entity, every reference selected here is marked for creation
	 * propagation: its counterpart is inserted together with the reference's attributes, and ordinary attribute
	 * propagation skips it. References whose counterpart survives the scope change are not selected and stay
	 * unmarked, because ordinary attribute propagation is what carries their attribute edits to the counterpart.
	 * When the upsert moves an existing entity, rows the explicit reconciliation already handled are skipped as well:
	 * a mirror queued for removal or paired with a replacement primary, and a self primary queued for removal or
	 * already paired with a replacement mirror. A row of a reference allowing duplicates that only
	 * `removedRepresentativeReferenceKeyPredicate` selected is skipped too while its exact counterpart exists and no
	 * removal of it is queued: the removed row carried the same representative values only because this upsert
	 * edited it before removing it.
	 *
	 * Without a scope change, a duplicate reference the upsert inserted is selected whenever no counterpart has its
	 * exact key, even if the counterpart entity holds a row with the same representative values. That row mirrors
	 * another reference the upsert edits away from those values, and its edit or removal reaches the counterpart later.
	 *
	 * @param entityPrimaryKey           The primary key of the entity for which the missing
	 *                                    references need to be generated.
	 * @param mutationCollector          Collector used to store the generated mutations.
	 * @param dataStoreReader            Resolved data reader for the referenced entity type.
	 * @param existingEntityPks          Bitmap of existing entity primary keys used for
	 *                                    iterating and identifying existing entities.
	 * @param referenceSchema            The reference schema used to generate the missing
	 *                                    references.
	 * @param referencedSchemaName       The name of the schema in which the references are
	 *                                    being created.
	 * @param referencedEntityType       The type of the referenced entity that should be
	 *                                    checked and potentially created.
	 * @param partitionsProvider         Function that provides the partitions of the reference
	 *                                    pointing to the given entity primary key.
	 * @param referenceAttributeSupplier Supplier providing an array of reference attribute
	 *                                    mutations to be applied to the missing references.
	 * @param entityPrimaryKeyPredicate  A predicate that determines if the entity primary
	 *                                    key matches the criteria for insertion.
	 * @param removedRepresentativeReferenceKeyPredicate A predicate selecting the representative reference keys
	 *                                    removed earlier in this upsert, which are processed regardless of
	 *                                    `entityPrimaryKeyPredicate`. On a scope change, a duplicate row selected
	 *                                    only by it gets its counterpart recreated only when the exact counterpart is
	 *                                    missing or queued for removal.
	 * @param implicitMutations          A set of implicit mutation behaviors to be used for
	 *                                    generated external entity mutation.
	 * @throws GenericEvitaInternalError if a selected reference has no assigned key or cannot be rekeyed
	 */
	private void generateMissing(
		int entityPrimaryKey,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull DataStoreReader dataStoreReader,
		@Nonnull PersistentRoaringBitmap existingEntityPks,
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull String referencedSchemaName,
		@Nonnull String referencedEntityType,
		@Nonnull IntFunction<ReferencePartition[]> partitionsProvider,
		@Nonnull Function<ReferenceKey, Stream<ReferenceAttributeMutation>> referenceAttributeSupplier,
		@Nonnull IntObjPredicate<Serializable[]> entityPrimaryKeyPredicate,
		@Nonnull Predicate<RepresentativeReferenceKey> removedRepresentativeReferenceKeyPredicate,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations
	) {
		// on a scope change only the selected references are marked - a marked reference is skipped by ordinary
		// attribute propagation, which must still carry the edits of references whose counterpart survives
		final boolean scopeChanged = this.initialEntityScope != this.entityContainer.getScope();
		final PeekableIntIterator existingPrimaryKeysIterator = existingEntityPks.getIntIterator();
		final AtomicInteger nonExistentRefCounter = new AtomicInteger(0);
		while (existingPrimaryKeysIterator.hasNext()) {
			// this is the primary key of the referenced entity - the owner of a newly created reference
			final int ownerEntityPrimaryKey = existingPrimaryKeysIterator.next();
			// the explicit removal pass may have queued removal of this entity's own mirror, which must not get its
			// primary recreated below
			final boolean checkPendingSelfRemoval = this.changingExistingEntityScope && scopeChanged &&
				isSelfCounterpart(ownerEntityPrimaryKey, entityPrimaryKey, referencedEntityType) &&
				getReferenceKeyManager().hasPendingSelfRemovals();
			//noinspection rawtypes
			final List<LocalMutation> localMutations = new ArrayList<>(32);
			// but we need to match only those, our entity refers to via this reference and doesn't exist
			final ReferencePartition[] partitions = partitionsProvider.apply(ownerEntityPrimaryKey);
			if (referenceSchema instanceof ReflectedReferenceSchema rrs) {
				// if we work with the reflected reference schema
				// we need to look up for reference internal PKs in external referenceStoragePart (fetch)
				final ReferenceKey reflectedReferenceKey = new ReferenceKey(rrs.getName(), ownerEntityPrimaryKey);
				final ArrayList<PrimaryReferenceKeyWithRepresentativeAttributes> primaryReferenceKeys =
					new ArrayList<>(partitions.length);
				for (final ReferencePartition partition : partitions) {
					final Serializable[] representativeAttributeValues = partition
						.getRepresentativeReferenceKey()
						.representativeAttributeValues();
					final RepresentativeReferenceKey rrk = new RepresentativeReferenceKey(
						new ReferenceKey(referenceSchema.getName(), ownerEntityPrimaryKey),
						representativeAttributeValues
					);
					if (
						entityPrimaryKeyPredicate.test(ownerEntityPrimaryKey, representativeAttributeValues) ||
							removedRepresentativeReferenceKeyPredicate.test(rrk)
					) {
						if (this.changingExistingEntityScope && scopeChanged &&
							(checkPendingSelfRemoval || getReferenceKeyManager().hasMirrorReplacements())) {
							final ReferenceContract mirror = this.referencesStorageContainer.findReference(
								referenceSchema, reflectedReferenceKey, representativeAttributeValues
							).orElse(null);
							if (mirror != null && getReferenceKeyManager().isMirrorHandled(mirror.getReferenceKey())) {
								continue;
							}
						}
						primaryReferenceKeys.add(
							new PrimaryReferenceKeyWithRepresentativeAttributes(
								findPrimaryReferenceKey(
									dataStoreReader,
									ownerEntityPrimaryKey,
									rrs,
									new ReferenceKey(rrs.getReflectedReferenceName(), entityPrimaryKey),
									representativeAttributeValues,
									referencesStoragePart -> {
										final int lastUsedPrimaryKey = referencesStoragePart == null ?
											0 : referencesStoragePart.getLastUsedPrimaryKey();
										// make up new internal primary key from the known last used primary key
										// target container will adapt the key we assign here
										return new ReferenceKey(
											rrs.getReflectedReferenceName(),
											entityPrimaryKey,
											// if the reference storage part is not present, we will start from 1
											// (created reference will be the first one)
											lastUsedPrimaryKey + nonExistentRefCounter.incrementAndGet()
										);
									}
								),
								representativeAttributeValues
							)
						);
					}
				}

				// now we need to replace assigned reflected reference internal PKs according to the found ones
				// in the primary container, entire operation needs to be performed in a single procedure
				final int replacedReferencesCount = this.referencesStorageContainer.replaceReferences(
					rrs, reflectedReferenceKey,
					examinedRepresentativeAttributeValues -> {
						for (int i = 0; i < primaryReferenceKeys.size(); i++) {
							if (
								Arrays.equals(
									examinedRepresentativeAttributeValues,
									primaryReferenceKeys.get(i).representativeAttributeValues()
								)
							) {
								return i;
							}
						}
						return -1;
					},
					(index, reference) -> {
						final Reference newReference = new Reference(
							primaryReferenceKeys.get(index).referenceKey().internalPrimaryKey(),
							reference
						);
						final ReferenceKey oldKey = reference.getReferenceKey();
						if (scopeChanged) {
							getReferenceKeyManager().markReferenceForCreationPropagation(oldKey);
						}
						getReferenceKeyManager().reassignReferenceKey(
							oldKey, newReference.getReferenceKey(), this.changingExistingEntityScope
						);
						return newReference;
					}
				);
				Assert.isPremiseValid(
					primaryReferenceKeys.size() == replacedReferencesCount,
					"All references must be replaced!"
				);
				// after that we can generate attribute mutations - the reference key is now stable
				for (PrimaryReferenceKeyWithRepresentativeAttributes primaryReferenceKey : primaryReferenceKeys) {
					final ReferenceKey refKey = primaryReferenceKey.referenceKey();
					Assert.isPremiseValid(
						refKey.isKnownInternalPrimaryKey(),
						"Expected known internal primary key here!"
					);
					addMutations(
						localMutations,
						entityPrimaryKey, ownerEntityPrimaryKey,
						getReferenceKeyManager().isReferenceMarkedForCreationPropagation(
							new ReferenceKey(rrs.getName(), ownerEntityPrimaryKey, refKey.internalPrimaryKey())
						),
						refKey,
						referencedSchemaName, referenceSchema.getName(), referenceAttributeSupplier
					);
				}
			} else {
				// if we work with the standard reference schema,
				// we will look up for reference internal PKs in the current referenceStoragePart
				// a duplicate inserted at the representative values of a row this upsert edits away still lacks its
				// counterpart although the counterpart entity holds one with those values - see the method doc
				final boolean checkInsertedDuplicates =
					!scopeChanged && referenceSchema.getCardinality().allowsDuplicates();
				for (ReferencePartition partition : partitions) {
					final Serializable[] representativeAttributeValues = partition
						.getRepresentativeReferenceKey()
						.representativeAttributeValues();
					final ReferenceKey referenceKey = new ReferenceKey(referenceSchema.getName(), ownerEntityPrimaryKey);
					final RepresentativeReferenceKey rrk = new RepresentativeReferenceKey(referenceKey, representativeAttributeValues);
					// the counterpart entity holds no counterpart with these representative values
					final boolean counterpartMissing =
						entityPrimaryKeyPredicate.test(ownerEntityPrimaryKey, representativeAttributeValues);
					final boolean partitionSelected =
						counterpartMissing || removedRepresentativeReferenceKeyPredicate.test(rrk);
					if (partitionSelected || checkInsertedDuplicates) {
						this.referencesStorageContainer.findReference(
							referenceSchema, new ReferenceKey(referenceSchema.getName(), ownerEntityPrimaryKey),
							representativeAttributeValues
						).ifPresent(
							reference -> {
								final ReferenceKey refKey = reference.getReferenceKey();
								if (!partitionSelected && !isInsertedWithoutExactCounterpart(
									referencedSchemaName, referencedEntityType, ownerEntityPrimaryKey, entityPrimaryKey,
									refKey
								)) {
									return;
								}
								if (this.changingExistingEntityScope && scopeChanged) {
									final boolean selfCounterpart = isSelfCounterpart(
										ownerEntityPrimaryKey, entityPrimaryKey, referencedEntityType
									);
									if (selfCounterpart && getReferenceKeyManager().isSelfPrimaryHandled(refKey)) {
										return;
									}
									// A dropped row may have briefly taken this rank, so the counterpart found by
									// rank may be its mirror. Recreate only a counterpart whose exact key is missing
									// or queued for removal - the internal key tells this row's counterpart apart
									// from another row's counterpart with the same rank.
									if (!counterpartMissing && referenceSchema.getCardinality().allowsDuplicates() &&
										hasSurvivingExactCounterpart(
											referencedSchemaName, referencedEntityType, ownerEntityPrimaryKey,
											entityPrimaryKey, refKey, selfCounterpart
										)) {
										return;
									}
								}
								Assert.isPremiseValid(
									refKey.isKnownInternalPrimaryKey(),
									"Expected known internal primary key here!"
								);
								if (scopeChanged) {
									getReferenceKeyManager().markReferenceForCreationPropagation(refKey);
								}
								addMutations(
									localMutations,
									entityPrimaryKey,
									ownerEntityPrimaryKey,
									getReferenceKeyManager().isReferenceMarkedForCreationPropagation(refKey),
									refKey,
									referencedSchemaName, referenceSchema.getName(), referenceAttributeSupplier
								);
							}
						);
					}
				}
			}
			// finally, create enclosing entity mutation that will create the reference
			if (!localMutations.isEmpty()) {
				mutationCollector.addExternalMutation(
					new ServerEntityUpsertMutation(
						referencedEntityType, ownerEntityPrimaryKey, EntityExistence.MUST_EXIST,
						implicitMutations,
						true,
						true,
						localMutations.toArray(LocalMutation[]::new)
					)
				);
			}
		}
	}

	/**
	 * Checks whether a duplicate reference inserted by this upsert still lacks its own counterpart. The counterpart
	 * entity may still hold a row with the same representative attribute values that mirrors another reference - one
	 * this upsert edits away from those values, and possibly removes - because its edit and removal reach the
	 * counterpart later. A presence check by representative values therefore cannot tell whether the inserted
	 * reference is mirrored.
	 *
	 * @param referencedSchemaName  name of the counterpart reference
	 * @param referencedEntityType  collection containing the counterpart entity
	 * @param ownerEntityPrimaryKey primary key of the counterpart entity
	 * @param entityPrimaryKey      primary key of the currently mutated entity
	 * @param refKey                full key of the local reference row
	 * @return true when the row was inserted by this upsert and no live counterpart has its exact key
	 */
	private boolean isInsertedWithoutExactCounterpart(
		@Nonnull String referencedSchemaName,
		@Nonnull String referencedEntityType,
		int ownerEntityPrimaryKey,
		int entityPrimaryKey,
		@Nonnull ReferenceKey refKey
	) {
		return getReferenceKeyManager().isReferenceMarkedForCreationPropagation(refKey) &&
			!containsExactReference(
				getReferencesStoragePart(referencedEntityType, ownerEntityPrimaryKey),
				new ReferenceKey(referencedSchemaName, entityPrimaryKey, refKey.internalPrimaryKey())
			);
	}

	/**
	 * Checks whether the counterpart entity still holds the exact counterpart of a local row and no removal of it is
	 * queued in this upsert.
	 *
	 * @param referencedSchemaName  name of the counterpart reference
	 * @param referencedEntityType  collection containing the counterpart entity
	 * @param ownerEntityPrimaryKey primary key of the counterpart entity
	 * @param entityPrimaryKey      primary key of the currently mutated entity
	 * @param refKey                full key of the local reference row
	 * @param selfCounterpart       whether the counterpart lives on the currently mutated entity itself
	 * @return true when the exact counterpart exists and stays
	 */
	private boolean hasSurvivingExactCounterpart(
		@Nonnull String referencedSchemaName,
		@Nonnull String referencedEntityType,
		int ownerEntityPrimaryKey,
		int entityPrimaryKey,
		@Nonnull ReferenceKey refKey,
		boolean selfCounterpart
	) {
		final ReferenceKey counterpartKey = new ReferenceKey(
			referencedSchemaName, entityPrimaryKey, refKey.internalPrimaryKey()
		);
		final ReferenceKeyManager keyManager = getReferenceKeyManager();
		final boolean removalPending = selfCounterpart ?
			keyManager.isSelfRemovalPending(counterpartKey) :
			keyManager.isCounterpartRemovalPending(referencedEntityType, ownerEntityPrimaryKey, counterpartKey);
		return !removalPending && containsExactReference(
			getReferencesStoragePart(referencedEntityType, ownerEntityPrimaryKey), counterpartKey
		);
	}

	/**
	 * Adds mutations to the provided list of local mutations based on the given parameters.
	 * This method is used to insert a new reference mutation while applying derived attributes
	 * through a supplier function.
	 *
	 * @param localMutations               the list of local mutations to which the new mutation will be added
	 * @param entityPrimaryKey             the primary key of the entity for which the mutation is being created
	 * @param ownerEntityPrimaryKey        the primary key of the owner entity
	 * @param createReference              true to insert the counterpart reference before its attributes, false to
	 *                                      replay the attributes on the existing counterpart only
	 * @param primaryReferenceKey          the primary reference key associated with the mutation
	 * @param referencedSchemaName         the schema name of the entity being referenced
	 * @param referenceSchemaName          the schema name of the reference
	 * @param referenceAttributeSupplier   a supplier function to derive reference attribute mutations
	 *                                      based on the provided reference key
	 */
	private static void addMutations(
		@SuppressWarnings("rawtypes") @Nonnull List<LocalMutation> localMutations,
		int entityPrimaryKey,
		int ownerEntityPrimaryKey,
		boolean createReference,
		@Nonnull ReferenceKey primaryReferenceKey,
		@Nonnull String referencedSchemaName,
		@Nonnull String referenceSchemaName,
		@Nonnull Function<ReferenceKey, Stream<ReferenceAttributeMutation>> referenceAttributeSupplier
	) {
		if (createReference) {
			localMutations.add(
				new InsertReferenceMutation(
					// reflected references copy internal PK of the reference they reflect
					new ReferenceKey(
						referencedSchemaName,
						entityPrimaryKey,
						primaryReferenceKey.internalPrimaryKey()
					)
				)
			);
		}
		referenceAttributeSupplier.apply(
			new ReferenceKey(
				referenceSchemaName,
				ownerEntityPrimaryKey,
				primaryReferenceKey.internalPrimaryKey()
			)
		).forEach(localMutations::add);
	}

	/**
	 * Removes all existing references for the specified primary key entity.
	 * Iterates through the provided existing entity primary keys and identifies references that match the criteria
	 * to then remove them using the mutation collector.
	 *
	 * @param entityPrimaryKey          The primary key of the entity for which references are to be removed.
	 * @param mutationCollector         The collector used for adding mutations to modify entity references.
	 * @param existingEntityPks         A bitmap containing the primary keys of existing entities to process.
	 * @param referenceSchema           schema of the local reference whose counterpart is being removed
	 * @param referencePredicate        selects live or dropped local rows for this removal
	 * @param referencedSchemaName      The name of the schema for the referenced entities.
	 * @param referencedEntityType      The type of the referenced entities.
	 * @param entityPrimaryKeyPredicate A predicate that determines if the entity primary
	 *                                 key matches the criteria for removal.
	 */
	private void removeExistingEntityPks(
		int entityPrimaryKey,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull PersistentRoaringBitmap existingEntityPks,
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull String referencedSchemaName,
		@Nonnull String referencedEntityType,
		@Nonnull IntObjPredicate<Serializable[]> entityPrimaryKeyPredicate,
		@Nonnull Predicate<ReferenceContract> referencePredicate
	) {
		// and for all of those create missing references
		final RepresentativeAttributeDefinition rad = referenceSchema.getRepresentativeAttributeDefinition();
		final PeekableIntIterator existingPrimaryKeysIterator = existingEntityPks.getIntIterator();
		while (existingPrimaryKeysIterator.hasNext()) {
			final int epk = existingPrimaryKeysIterator.next();
			final List<ReferenceContract> referencesToRemove = this.referencesStorageContainer.findAllReferences(
				new ReferenceKey(referenceSchema.getName(), epk), referencePredicate
			);
			if (!referencesToRemove.isEmpty()) {
				final List<LocalMutation<?, ?>> localMutations = new ArrayList<>(referencesToRemove.size());
				for (final ReferenceContract removedReference : referencesToRemove) {
					if (entityPrimaryKeyPredicate.test(epk, rad.getRepresentativeValues(removedReference))) {
						localMutations.add(
							new RemoveReferenceMutation(
								new ReferenceKey(
									referencedSchemaName,
									entityPrimaryKey,
									removedReference.getReferenceKey().internalPrimaryKey()
								)
							)
						);
					}
				}
				// if the dropped reference is present, we need to remove it
				mutationCollector.addExternalMutation(
					new ServerEntityUpsertMutation(
						referencedEntityType, epk, EntityExistence.MUST_EXIST,
						EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES),
						true,
						true,
						localMutations.toArray(LocalMutation[]::new)
					)
				);
			}
		}
	}

	/**
	 * Queues removal of the counterparts of local rows, addressing each counterpart by its exact key. Scope changes use
	 * it for rows whose relation the move stops maintaining and for rows the move retires; explicit removals of
	 * references allowing duplicates use it because a dropped row's counterpart may still carry the representative
	 * values from before an edit in this upsert.
	 *
	 * @param entityPrimaryKey     primary key of the currently mutated entity
	 * @param mutationCollector    collector for generated mutations
	 * @param existingEntityPks    primary keys of counterpart entities to process
	 * @param referenceName        name of the reference on the currently mutated entity
	 * @param referencedSchemaName name of the counterpart reference
	 * @param referencedEntityType collection containing the counterpart entities
	 * @param referencePredicate   selects the local rows whose counterparts are considered
	 * @param counterpartPredicate decides for a local row and the full key of its counterpart whether its removal is
	 *                             queued; it may register the removal as pending, which later passes consult
	 */
	private void removeCounterparts(
		int entityPrimaryKey,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull PersistentRoaringBitmap existingEntityPks,
		@Nonnull String referenceName,
		@Nonnull String referencedSchemaName,
		@Nonnull String referencedEntityType,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		@Nonnull BiPredicate<ReferenceContract, ReferenceKey> counterpartPredicate
	) {
		final PeekableIntIterator iterator = existingEntityPks.getIntIterator();
		while (iterator.hasNext()) {
			final int epk = iterator.next();
			final List<ReferenceContract> referencesToRemove = this.referencesStorageContainer.findAllReferences(
				new ReferenceKey(referenceName, epk), referencePredicate
			);
			if (!referencesToRemove.isEmpty()) {
				final List<LocalMutation<?, ?>> localMutations = new ArrayList<>(referencesToRemove.size());
				for (final ReferenceContract reference : referencesToRemove) {
					final ReferenceKey counterpartKey = new ReferenceKey(
						referencedSchemaName, entityPrimaryKey, reference.getReferenceKey().internalPrimaryKey()
					);
					if (counterpartPredicate.test(reference, counterpartKey)) {
						localMutations.add(new RemoveReferenceMutation(counterpartKey));
					}
				}
				if (!localMutations.isEmpty()) {
					addCounterpartUpsert(mutationCollector, referencedEntityType, epk, localMutations);
				}
			}
		}
	}

	/**
	 * Queues the counterpart side of this entity's reference changes as a generated upsert of the counterpart entity,
	 * which must exist, with reference attribute generation enabled.
	 *
	 * @param mutationCollector collector of the current upsert
	 * @param entityType        collection of the counterpart entity
	 * @param entityPrimaryKey  primary key of the counterpart entity
	 * @param mutations         reference mutations to apply to the counterpart entity
	 */
	private static void addCounterpartUpsert(
		@Nonnull MutationCollector mutationCollector,
		@Nonnull String entityType,
		int entityPrimaryKey,
		@Nonnull List<LocalMutation<?, ?>> mutations
	) {
		mutationCollector.addExternalMutation(
			new ServerEntityUpsertMutation(
				entityType, entityPrimaryKey, EntityExistence.MUST_EXIST,
				EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES),
				true,
				true,
				mutations.toArray(LocalMutation[]::new)
			)
		);
	}

	/**
	 * Checks the single governing visibility rule for reflected references: the relation between an entity living in
	 * `entityScope` and its counterpart living in `counterpartScope` is *maintained* if and only if both reference
	 * schemas (the primary one and the reflected one) are indexed in every scope the relation spans. When the rule is
	 * not met the mirror cannot be kept in sync and must be discarded rather than left in a silently divergent state.
	 *
	 * @param referenceSchema  reference schema on the side of the currently mutated entity
	 * @param counterpartSchema reference schema on the side of the counterpart (referenced) entity
	 * @param entityScope      scope the currently mutated entity lives in (or is being moved to)
	 * @param counterpartScope scope the counterpart entity currently lives in
	 * @return true when the reflected reference relation is maintained for the given scope span
	 */
	private static boolean isRelationMaintained(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceSchemaContract counterpartSchema,
		@Nonnull Scope entityScope,
		@Nonnull Scope counterpartScope
	) {
		return referenceSchema.isIndexedInScope(entityScope) &&
			referenceSchema.isIndexedInScope(counterpartScope) &&
			counterpartSchema.isIndexedInScope(entityScope) &&
			counterpartSchema.isIndexedInScope(counterpartScope);
	}

	/**
	 * Partitions the provided referenced primary keys by the scope the referenced entity currently exists in. Result
	 * is an array indexed by {@link Scope#ordinal()}; primary keys not present in any scope's global index (removed
	 * or not yet created entities) are collected in the extra bitmap at index {@code Scope.values().length}. Slots
	 * for scopes with no matching primary keys are left {@code null} to avoid unnecessary allocations.
	 *
	 * @param referencedDataStoreReader reader of the referenced entity collection
	 * @param referencedPrimaryKeys     referenced primary keys to partition
	 * @return array of bitmaps indexed by scope ordinal, with non-existent primary keys at the last index
	 */
	@Nonnull
	private static PersistentRoaringBitmap[] partitionReferencedPksByScope(
		@Nonnull DataStoreReader referencedDataStoreReader,
		@Nonnull PersistentRoaringBitmap referencedPrimaryKeys
	) {
		final Scope[] scopes = Scope.values();
		final PersistentRoaringBitmap[] result = new PersistentRoaringBitmap[scopes.length + 1];
		PersistentRoaringBitmap remaining = referencedPrimaryKeys;
		for (Scope scope : scopes) {
			if (remaining.isEmpty()) {
				break;
			}
			final GlobalEntityIndex globalIndex = referencedDataStoreReader.getIndexIfExists(
				new EntityIndexKey(EntityIndexType.GLOBAL, scope),
				entityIndexKey -> null
			);
			if (globalIndex != null) {
				final PersistentRoaringBitmap pksInScope = PersistentRoaringBitmap.and(
					remaining,
					getRoaringBitmap(globalIndex.getAllPrimaryKeys())
				);
				if (!pksInScope.isEmpty()) {
					result[scope.ordinal()] = pksInScope;
					remaining = PersistentRoaringBitmap.andNot(remaining, pksInScope);
				}
			}
		}
		result[scopes.length] = remaining;
		return result;
	}

	/**
	 * Creates a predicate testing whether the counterpart side of the relation is already established in the
	 * partition of the referenced collection in the given scope. The partitions follow the scope of the entity they
	 * index, so the check must always be performed in the scope the counterpart entity currently lives in. A missing
	 * partition reads as "absent". Only the owners of the partition are read, so the partition is resolved for an
	 * owner read - one the registry holds a row for answers from its row (see {@link ReferencePartitions}).
	 *
	 * The by-key resolution behind the predicate remembers the registry rows it read and must not outlive the state it
	 * read them from (see {@link ReferencePartitions#resolverByKeyForOwnerRead}). The predicate keeps to that: it is
	 * created for one call of {@link #generateMissing} or {@link #removeExistingEntityPks}, and both only collect
	 * mutations while they test it - the collected mutations run later, so no registry row is written during its life.
	 * A change that keeps the predicate across a write of a registry row breaks the resolution silently.
	 *
	 * @param hardReference        true when the reference name equals the counterpart schema name
	 * @param dataStoreReader      reader of the referenced entity collection
	 * @param referencedSchemaName name of the counterpart reference schema
	 * @param entityPrimaryKey     primary key of the currently mutated entity
	 * @param usedScope            scope the counterpart entity lives in
	 * @return predicate testing counterpart reduced index membership
	 */
	@Nonnull
	private static IntObjPredicate<Serializable[]> createCounterpartPresencePredicate(
		boolean hardReference,
		@Nonnull DataStoreReader dataStoreReader,
		@Nonnull String referencedSchemaName,
		int entityPrimaryKey,
		@Nonnull Scope usedScope
	) {
		final Function<RepresentativeReferenceKey, ReferencePartition> partitionByKey =
			ReferencePartitions.resolverByKeyForOwnerRead(dataStoreReader, usedScope, referencedSchemaName);
		if (hardReference) {
			// the partition of the given entity primary key
			return (epk, representativeAttributeValues) -> {
				// a missing partition reads as "absent"
				final ReferencePartition targetPartition = partitionByKey.apply(
					new RepresentativeReferenceKey(
						new ReferenceKey(referencedSchemaName, epk),
						representativeAttributeValues
					)
				);
				// always check this entity primary key
				return targetPartition != null && targetPartition.getAllPrimaryKeys().contains(entityPrimaryKey);
			};
		} else {
			// always the partition of this entity
			return (epk, representativeAttributeValues) -> {
				// a missing partition reads as "absent"
				final ReferencePartition targetPartition = partitionByKey.apply(
					new RepresentativeReferenceKey(
						new ReferenceKey(referencedSchemaName, entityPrimaryKey),
						representativeAttributeValues
					)
				);
				return targetPartition != null && targetPartition.getAllPrimaryKeys().contains(epk);
			};
		}
	}

	/**
	 * Discards this entity's own reflected references pointing to the provided referenced primary keys by emitting
	 * local {@link RemoveReferenceMutation} mutations. Used when a scope transition breaks the visibility rule - the
	 * mirror is removed from this entity only, the primary reference on the counterpart entity is left untouched so
	 * the mirror can be recreated from it when visibility is regained. A self mirror already selected for explicit
	 * removal is left to that removal.
	 *
	 * @param referenceName         name of the reflected reference schema
	 * @param referencedPrimaryKeys primary keys of the counterpart entities whose mirrors are to be discarded
	 * @param mutationCollector     collector for the generated local mutations
	 */
	private void discardLocalReflectedReferences(
		@Nonnull String referenceName,
		@Nonnull PersistentRoaringBitmap referencedPrimaryKeys,
		@Nonnull MutationCollector mutationCollector
	) {
		final PeekableIntIterator iterator = referencedPrimaryKeys.getIntIterator();
		while (iterator.hasNext()) {
			final int epk = iterator.next();
			final List<ReferenceContract> localReferences = this.referencesStorageContainer.findAllReferences(
				new ReferenceKey(referenceName, epk), Droppable::exists
			);
			for (ReferenceContract localReference : localReferences) {
				final ReferenceKey referenceKey = localReference.getReferenceKey();
				if (!this.changingExistingEntityScope || !getReferenceKeyManager().isSelfRemovalPending(referenceKey)) {
					mutationCollector.addLocalMutation(new RemoveReferenceMutation(referenceKey));
				}
			}
		}
	}

	/**
	 * Finds the scope the referenced entity with the given primary key currently exists in by probing the global
	 * indexes of the referenced collection in all scopes.
	 *
	 * @param referencedDataStoreReader reader of the referenced entity collection
	 * @param referencedPrimaryKey      primary key of the referenced entity
	 * @return scope the referenced entity lives in, or null when it does not exist in any scope
	 */
	@Nullable
	private static Scope findScopeOfReferencedEntity(
		@Nonnull DataStoreReader referencedDataStoreReader,
		int referencedPrimaryKey
	) {
		for (Scope scope : Scope.values()) {
			final GlobalEntityIndex globalIndex = referencedDataStoreReader.getIndexIfExists(
				new EntityIndexKey(EntityIndexType.GLOBAL, scope),
				entityIndexKey -> null
			);
			if (globalIndex != null && globalIndex.contains(referencedPrimaryKey)) {
				return scope;
			}
		}
		return null;
	}

	/**
	 * Checks whether the references storage container holds an existing (non-dropped) reference with the given key.
	 * Unlike {@link ReferencesStoragePart#contains(ReferenceKey)} this method ignores references dropped earlier in
	 * the same transaction, so a previously discarded mirror does not block its own recreation.
	 *
	 * @param referencesStorageContainer container with the entity references
	 * @param referenceKey               reference key to look up
	 * @return true when an existing reference with the given key is present
	 */
	private static boolean containsExistingReference(
		@Nonnull ReferencesStoragePart referencesStorageContainer,
		@Nonnull ReferenceKey referenceKey
	) {
		final List<ReferenceContract> references = referencesStorageContainer.findAllReferences(
			new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey()), Droppable::exists
		);
		for (final ReferenceContract reference : references) {
			if (reference.getReferenceKey().equals(referenceKey)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Checks whether the storage container holds a live reference with the exact internal key.
	 * Unlike {@link ReferencesStoragePart#contains(ReferenceKey)} this method ignores references dropped earlier in
	 * the same transaction, so a previously discarded mirror does not block its own recreation.
	 *
	 * @param referencesStorageContainer container with the entity references
	 * @param referenceKey               full key of the pre-existing or assigned row
	 * @return true when an existing reference with the given key is present
	 */
	private static boolean containsExactReference(
		@Nonnull ReferencesStoragePart referencesStorageContainer,
		@Nonnull ReferenceKey referenceKey
	) {
		final List<ReferenceContract> references = referencesStorageContainer.findAllReferences(
			new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey()), Droppable::exists
		);
		for (final ReferenceContract reference : references) {
			if (reference.getReferenceKey().internalPrimaryKey() == referenceKey.internalPrimaryKey()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Decides whether the reflected row derived from a primary still has to be inserted on this entity. Outside a
	 * scope move the row counts as present when a live reference equal to its key exists. During a move only a live
	 * row with exactly this internal key counts, and a key the upsert removed is never inserted again.
	 *
	 * @param referencesStorageContainer references of this entity, or null when it has none yet
	 * @param insertedRefKey             full key of the reflected row to insert
	 * @return true when the row must be inserted
	 */
	private boolean isReflectionInsertionNeeded(
		@Nullable ReferencesStoragePart referencesStorageContainer,
		@Nonnull ReferenceKey insertedRefKey
	) {
		if (!this.changingExistingEntityScope) {
			return referencesStorageContainer == null ||
				!containsExistingReference(referencesStorageContainer, insertedRefKey);
		}
		return (referencesStorageContainer == null ||
			!containsExactReference(referencesStorageContainer, insertedRefKey)) &&
			getReferenceKeyManager().isReferenceKeyNotRemoved(insertedRefKey);
	}

	/**
	 * Tells whether the entity at the other end of a reference is this entity itself.
	 *
	 * @param counterpartPrimaryKey primary key of the entity at the other end
	 * @param entityPrimaryKey      primary key of this entity
	 * @param counterpartEntityType collection of the entity at the other end
	 * @return true for a self-reference
	 */
	private boolean isSelfCounterpart(
		int counterpartPrimaryKey,
		int entityPrimaryKey,
		@Nonnull String counterpartEntityType
	) {
		return counterpartPrimaryKey == entityPrimaryKey && this.entityType.equals(counterpartEntityType);
	}

	/**
	 * Selects the local rows this upsert retired from their pairs before the scope move.
	 *
	 * @param reference local row of this entity
	 * @return true when the upsert removed the row while it was still paired
	 */
	private boolean isScopeRetiredRow(@Nonnull ReferenceContract reference) {
		return getReferenceKeyManager().isScopeRetiredReference(reference.getReferenceKey());
	}

	/**
	 * Creates the storage-part executor of one entity's mutation and reads (and caches) the entity's body.
	 *
	 * @param dataStoreUpdater        buffer the changed storage parts are written to on {@link #commit()}
	 * @param dataStoreReader         reader of the entity's own collection
	 * @param catalogVersion          catalog version the storage parts are read in
	 * @param entityPrimaryKey        primary key of the mutated entity
	 * @param requiresExisting        expected existence of the entity, verified when its body is read
	 * @param catalogSchemaAccessor   supplier of the current catalog schema
	 * @param schemaAccessor          supplier of the current schema of the mutated entity's collection
	 * @param dataStoreReaderAccessor resolves the data store reader of another collection, NULL when it does not exist
	 * @param inFlightAccessorLookup  finds the executors of other entities mutated within the same root mutation
	 * @param priceInternalIdSupplier supplier of new internal price ids
	 * @param entityRemovedEntirely   true when the mutation removes the entity
	 */
	public ContainerizedLocalMutationExecutor(
		@Nonnull DataStoreMemoryBuffer dataStoreUpdater,
		@Nonnull DataStoreReader dataStoreReader,
		long catalogVersion,
		int entityPrimaryKey,
		@Nonnull EntityExistence requiresExisting,
		@Nonnull Supplier<CatalogSchema> catalogSchemaAccessor,
		@Nonnull Supplier<EntitySchema> schemaAccessor,
		@Nonnull Function<String, DataStoreReader> dataStoreReaderAccessor,
		@Nonnull InFlightEntityAccessorLookup inFlightAccessorLookup,
		@Nonnull IntSupplier priceInternalIdSupplier,
		boolean entityRemovedEntirely
	) {
		this.catalogVersion = catalogVersion;
		this.dataStoreReader = dataStoreReader;
		this.dataStoreUpdater = dataStoreUpdater;
		this.catalogSchemaAccessor = catalogSchemaAccessor;
		this.schemaAccessor = schemaAccessor;
		this.dataStoreReaderAccessor = dataStoreReaderAccessor;
		this.inFlightAccessorLookup = inFlightAccessorLookup;
		this.priceInternalIdSupplier = priceInternalIdSupplier;
		this.entityPrimaryKey = entityPrimaryKey;
		this.entityType = schemaAccessor.get().getName();
		this.entityContainer = getEntityStoragePart(this.entityType, entityPrimaryKey, requiresExisting);
		this.initialEntityScope = this.entityContainer.getScope();
		this.requiresExisting = requiresExisting;
		this.entityRemovedEntirely = entityRemovedEntirely;
	}

	/**
	 * Decides, before the first local mutation, whether the upsert moves an existing entity: true only when the entity
	 * already exists and the upsert requests a scope other than the one it was loaded in. Deciding up front lets the
	 * reconciliation also track reference edits that precede the scope write in the batch. Otherwise the executor stays
	 * on the ordinary same-scope path.
	 *
	 * @param requestedScopes bit mask of the scopes the upsert writes, bit `n` standing for the scope with ordinal `n`
	 */
	public void prepareScopeChange(int requestedScopes) {
		this.changingExistingEntityScope =
			(requestedScopes & ~(1 << this.initialEntityScope.ordinal())) != 0 && !this.entityContainer.isNew();
	}

	/**
	 * Tells the collector whether to run the scope-move steps around the batch: preparing the index executor before
	 * the first local mutation and finishing the mirror replacements after the implicit batches.
	 *
	 * @return whether the prepared upsert moves an existing entity between scopes; meaningful once
	 *         {@link #prepareScopeChange(int)} has run
	 */
	public boolean isChangingExistingEntityScope() {
		return this.changingExistingEntityScope;
	}

	/**
	 * Retrieves the body storage part of the entity by its type and primary key. This method either
	 * returns a cached entity storage part or fetches it from the data store if it's not cached.
	 * Additionally, it validates the existence of the entity based on the expectation provided.
	 *
	 * When the requested entity is another one than the entity mutated by this executor - of another type, or of the
	 * same type under another primary key - the part is not cached in this executor, and an entity of another type is
	 * read through the cross-entity data store reader. This enables expression evaluation proxies to transparently read
	 * storage parts from referenced or group entity collections.
	 *
	 * Every read of another entity - of any type, this method and its siblings alike - first asks the
	 * {@link InFlightEntityAccessorLookup} whether that entity is mutated within the same root mutation. If it is,
	 * the part comes from that entity's own executor, so the read sees what the root mutation has applied to it
	 * but not yet committed; that executor read and verified the body against its own expectation when it was
	 * created, so `expects` is not verified again. Otherwise the part is read from the data store reader, which
	 * ignores `expects` too and returns an empty body for a missing entity - once within the root mutation, which
	 * keeps the parts it reads of the entities it does not mutate (see {@link ForeignEntityStorageParts}); the body,
	 * the attributes and the references are kept, the associated data and the prices are read every time.
	 *
	 * @param entityType the type of the entity being retrieved
	 * @param entityPrimaryKey the primary key of the entity to retrieve
	 * @param expects the expected existence state of the entity, which could be MUST_EXIST or MUST_NOT_EXIST
	 * @return the {@link EntityBodyStoragePart} for the given entity type and primary key
	 * @throws InvalidMutationException if the actual existence state of the entity doesn't match the expectation
	 */
	@Nonnull
	public EntityBodyStoragePart getEntityStoragePart(
		@Nonnull String entityType,
		int entityPrimaryKey,
		@Nonnull EntityExistence expects
	) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			return ofNullable(getCachedEntityStorageContainer(entityPrimaryKey))
				.orElseGet(() -> cacheEntityStorageContainer(
					entityPrimaryKey,
					ofNullable(this.dataStoreReader.fetch(this.catalogVersion, entityPrimaryKey, EntityBodyStoragePart.class))
						.map(it -> {
							if (expects == EntityExistence.MUST_NOT_EXIST && !it.isMarkedForRemoval()) {
								throw new InvalidMutationException(
									"There is already entity " + entityType + " with primary key "
										+ entityPrimaryKey + " present! Please fetch this entity and perform"
										+ " update operation on top of it."
								);
							} else if (expects == EntityExistence.MUST_EXIST && it.isMarkedForRemoval()) {
								throw new InvalidMutationException(
									"There is no entity " + entityType + " with primary key "
										+ entityPrimaryKey + " present! This means, that you're probably"
										+ " trying to update entity that has been already removed!"
								);
							}
							return it;
						})
						.orElseGet(() -> {
							if (expects == EntityExistence.MUST_EXIST) {
								throw new InvalidMutationException(
									"There is no entity " + entityType + " with primary key "
										+ entityPrimaryKey + " present! This means, that you're probably"
										+ " trying to update entity that has been already removed!"
								);
							} else {
								return new EntityBodyStoragePart(entityPrimaryKey);
							}
						})
				));
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getEntityStoragePart(entityType, entityPrimaryKey, expects);
			}
			// different entity the root mutation does not mutate — read once within the root mutation
			final ForeignEntityStorageParts foreignParts =
				this.inFlightAccessorLookup.getForeignEntityStorageParts(entityType, entityPrimaryKey);
			final EntityBodyStoragePart readBody = foreignParts == null ? null : foreignParts.getBody();
			if (readBody != null) {
				return readBody;
			}
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			final EntityBodyStoragePart body = ofNullable(
				reader.fetch(this.catalogVersion, entityPrimaryKey, EntityBodyStoragePart.class)
			).orElseGet(() -> new EntityBodyStoragePart(entityPrimaryKey));
			if (foreignParts != null) {
				foreignParts.setBody(body);
			}
			return body;
		}
	}

	/**
	 * Resolves the {@link DataStoreReader} for a different entity type using the cross-entity reader accessor.
	 * Used for cross-entity expression evaluation where storage parts (attributes, references, etc.) of
	 * a referenced or group entity need to be read from their own collection.
	 *
	 * The returned reader is the target collection's data store buffer, which provides access to both
	 * persistent storage and uncommitted changes within the current session.
	 *
	 * @param entityType the entity type to resolve the reader for
	 * @return a non-null data store reader for the specified entity type
	 * @throws GenericEvitaInternalError if no collection exists for the specified entity type
	 */
	@Nonnull
	private DataStoreReader getCrossEntityDataStoreReader(@Nonnull String entityType) {
		final DataStoreReader reader = this.dataStoreReaderAccessor.apply(entityType);
		if (reader == null) {
			throw new GenericEvitaInternalError(
				"Data store reader for entity type `" + entityType + "` not found. " +
					"This is required for cross-entity expression evaluation."
			);
		}
		return reader;
	}

	@Nonnull
	@Override
	public AttributesStoragePart getAttributeStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			return ofNullable(getCachedAttributeStorageContainer(entityPrimaryKey))
				.orElseGet(() -> {
					final EntityAttributesSetKey key = new EntityAttributesSetKey(entityPrimaryKey, null);
					return cacheAttributeStorageContainer(
						entityPrimaryKey,
						ofNullable(this.dataStoreReader.fetch(
							this.catalogVersion, key,
							AttributesStoragePart.class, AttributesStoragePart::computeUniquePartId
						)).orElseGet(() -> new AttributesStoragePart(entityPrimaryKey))
					);
				});
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getAttributeStoragePart(entityType, entityPrimaryKey);
			}
			// different entity the root mutation does not mutate — read once within the root mutation
			final ForeignEntityStorageParts foreignParts =
				this.inFlightAccessorLookup.getForeignEntityStorageParts(entityType, entityPrimaryKey);
			final AttributesStoragePart readAttributes =
				foreignParts == null ? null : foreignParts.getGlobalAttributes();
			if (readAttributes != null) {
				return readAttributes;
			}
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			final EntityAttributesSetKey key = new EntityAttributesSetKey(entityPrimaryKey, null);
			final AttributesStoragePart attributes = ofNullable(reader.fetch(
				this.catalogVersion, key, AttributesStoragePart.class, AttributesStoragePart::computeUniquePartId
			)).orElseGet(() -> new AttributesStoragePart(entityPrimaryKey));
			if (foreignParts != null) {
				foreignParts.setGlobalAttributes(attributes);
			}
			return attributes;
		}
	}

	@Nonnull
	@Override
	public AttributesStoragePart getAttributeStoragePart(
		@Nonnull String entityType, int entityPrimaryKey, @Nonnull Locale locale
	) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			final Map<Locale, AttributesStoragePart> attributesContainer =
				getOrCreateCachedLocalizedAttributesStorageContainer(entityPrimaryKey);
			return attributesContainer.computeIfAbsent(
				locale,
				language -> {
					final EntityAttributesSetKey key =
						new EntityAttributesSetKey(entityPrimaryKey, language);
					return ofNullable(this.dataStoreReader.fetch(
						this.catalogVersion, key,
						AttributesStoragePart.class, AttributesStoragePart::computeUniquePartId
					)).orElseGet(() -> new AttributesStoragePart(entityPrimaryKey, locale));
				}
			);
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getAttributeStoragePart(entityType, entityPrimaryKey, locale);
			}
			// different entity the root mutation does not mutate — read once within the root mutation
			final ForeignEntityStorageParts foreignParts =
				this.inFlightAccessorLookup.getForeignEntityStorageParts(entityType, entityPrimaryKey);
			final AttributesStoragePart readAttributes =
				foreignParts == null ? null : foreignParts.getLocalizedAttributes(locale);
			if (readAttributes != null) {
				return readAttributes;
			}
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			final EntityAttributesSetKey key = new EntityAttributesSetKey(entityPrimaryKey, locale);
			final AttributesStoragePart attributes = ofNullable(reader.fetch(
				this.catalogVersion, key, AttributesStoragePart.class, AttributesStoragePart::computeUniquePartId
			)).orElseGet(() -> new AttributesStoragePart(entityPrimaryKey, locale));
			if (foreignParts != null) {
				foreignParts.setLocalizedAttributes(locale, attributes);
			}
			return attributes;
		}
	}

	/**
	 * Reads an attribute value from a referenced entity's storage part. When `locale` is non-null, reads from
	 * the locale-specific attribute storage part; otherwise reads from the global (locale-agnostic) part.
	 * Used by local histogram triggers when the value source is
	 * {@link io.evitadb.core.expression.trigger.HistogramValueSource#REFERENCED_ENTITY_ATTRIBUTE}.
	 *
	 * @param entityType    the type of the referenced entity
	 * @param entityPK      the primary key of the referenced entity
	 * @param attributeName the name of the attribute to read
	 * @param locale        the locale for localized attributes, or `null` for non-localized
	 * @param scope         the expected scope — returns `null` when the referenced entity is in a different scope
	 * @return the attribute value, or null if the attribute doesn't exist, is dropped, or scope mismatch
	 */
	@Nullable
	public Serializable readReferencedEntityAttribute(
		@Nonnull String entityType,
		int entityPK,
		@Nonnull String attributeName,
		@Nullable Locale locale,
		@Nonnull Scope scope
	) {
		// scope check: referenced entity must be in the same scope
		final EntityBodyStoragePart bodyPart = getEntityStoragePart(entityType, entityPK, EntityExistence.MUST_EXIST);
		if (bodyPart.getScope() != scope) {
			return null;
		}
		final AttributesStoragePart attributesPart;
		if (locale != null) {
			attributesPart = getAttributeStoragePart(entityType, entityPK, locale);
		} else {
			attributesPart = getAttributeStoragePart(entityType, entityPK);
		}
		final AttributeKey key = locale != null
			? new AttributeKey(attributeName, locale)
			: new AttributeKey(attributeName);
		final AttributeValue attributeValue = attributesPart.findAttribute(key);
		if (attributeValue == null || attributeValue.value() == null || attributeValue.dropped()) {
			return null;
		}
		return NumberUtils.normalizeIfBigDecimal(attributeValue.value());
	}

	/**
	 * Returns the set of attribute locales for a referenced entity. Used by localized histogram triggers to
	 * discover all locales for which the referenced entity has localized attribute values.
	 *
	 * @param entityType the type of the referenced entity
	 * @param entityPK   the primary key of the referenced entity
	 * @return set of locales for which the entity has localized attribute values
	 */
	@Nonnull
	public Set<Locale> getReferencedEntityAttributeLocales(
		@Nonnull String entityType,
		int entityPK
	) {
		final EntityBodyStoragePart entityBody = getEntityStoragePart(entityType, entityPK, EntityExistence.MUST_EXIST);
		return entityBody.getAttributeLocales();
	}

	@Nonnull
	@Override
	public AssociatedDataStoragePart getAssociatedDataStoragePart(
		@Nonnull String entityType, int entityPrimaryKey, @Nonnull AssociatedDataKey key
	) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			final Map<AssociatedDataKey, AssociatedDataStoragePart> associatedDataContainer =
				getOrCreateCachedAssociatedDataStorageContainer(entityPrimaryKey);
			return associatedDataContainer.computeIfAbsent(
				key,
				associatedDataKey -> {
					final EntityAssociatedDataKey entityKey = new EntityAssociatedDataKey(
						entityPrimaryKey, key.associatedDataName(), key.locale()
					);
					return ofNullable(this.dataStoreReader.fetch(
						this.catalogVersion, entityKey,
						AssociatedDataStoragePart.class,
						AssociatedDataStoragePart::computeUniquePartId
					)).orElseGet(
						() -> new AssociatedDataStoragePart(entityPrimaryKey, associatedDataKey)
					);
				}
			);
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getAssociatedDataStoragePart(entityType, entityPrimaryKey, key);
			}
			// different entity (cross-entity or same-type parent) — non-cached read
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			final EntityAssociatedDataKey entityKey = new EntityAssociatedDataKey(
				entityPrimaryKey, key.associatedDataName(), key.locale()
			);
			return ofNullable(reader.fetch(
				this.catalogVersion, entityKey,
				AssociatedDataStoragePart.class, AssociatedDataStoragePart::computeUniquePartId
			)).orElseGet(() -> new AssociatedDataStoragePart(entityPrimaryKey, key));
		}
	}

	@Nonnull
	@Override
	public ReferencesStoragePart getReferencesStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			return ofNullable(getCachedReferenceStorageContainer(entityPrimaryKey))
				.orElseGet(() -> cacheReferencesStorageContainer(
					entityPrimaryKey,
					ofNullable(fetchCompleteReferences(this.dataStoreReader, entityPrimaryKey))
						.orElseGet(() -> new ReferencesStoragePart(entityPrimaryKey))
				));
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getReferencesStoragePart(entityType, entityPrimaryKey);
			}
			// different entity the root mutation does not mutate — read once within the root mutation
			final ForeignEntityStorageParts foreignParts =
				this.inFlightAccessorLookup.getForeignEntityStorageParts(entityType, entityPrimaryKey);
			final ReferencesStoragePart readReferences = foreignParts == null ? null : foreignParts.getReferences();
			if (readReferences != null) {
				return readReferences;
			}
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			final ReferencesStoragePart references = ofNullable(fetchCompleteReferences(reader, entityPrimaryKey))
				.orElseGet(() -> new ReferencesStoragePart(entityPrimaryKey));
			if (foreignParts != null) {
				foreignParts.setReferences(references);
			}
			return references;
		}
	}

	@Nonnull
	@Override
	public PricesStoragePart getPriceStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
		if (this.entityType.equals(entityType) && this.entityPrimaryKey == entityPrimaryKey) {
			// same entity — use cached approach
			return ofNullable(getCachedPricesStorageContainer(entityPrimaryKey))
				.orElseGet(() -> cachePricesStorageContainer(
					entityPrimaryKey,
					ofNullable(this.dataStoreReader.fetch(
						this.catalogVersion, entityPrimaryKey, PricesStoragePart.class
					)).orElseGet(() -> new PricesStoragePart(entityPrimaryKey))
				));
		} else {
			// different entity mutated within the same root mutation — its own executor holds the applied state
			final EntityStoragePartAccessor inFlightAccessor =
				this.inFlightAccessorLookup.findInFlightAccessor(entityType, entityPrimaryKey);
			if (inFlightAccessor != null) {
				return inFlightAccessor.getPriceStoragePart(entityType, entityPrimaryKey);
			}
			// different entity (cross-entity or same-type parent) — non-cached read
			final DataStoreReader reader = this.entityType.equals(entityType)
				? this.dataStoreReader
				: getCrossEntityDataStoreReader(entityType);
			return ofNullable(reader.fetch(
				this.catalogVersion, entityPrimaryKey, PricesStoragePart.class
			)).orElseGet(() -> new PricesStoragePart(entityPrimaryKey));
		}
	}

	@Override
	public void applyMutation(@Nonnull LocalMutation<?, ?> localMutation) {
		this.mutationApplied = true;
		final EntitySchema entitySchema = this.schemaAccessor.get();
		switch (localMutation) {
			case SetPriceInnerRecordHandlingMutation setPriceInnerRecordHandlingMutation ->
				updatePrices(entitySchema, setPriceInnerRecordHandlingMutation);
			case PriceMutation priceMutation -> updatePriceIndex(entitySchema, priceMutation);
			case ParentMutation parentMutation -> updateParent(entitySchema, parentMutation);
			case ReferenceMutation<?> referenceMutation -> updateReferences(entitySchema, referenceMutation);
			case AttributeMutation attributeMutation -> updateAttributes(entitySchema, attributeMutation);
			case AssociatedDataMutation associatedDataMutation ->
				updateAssociatedData(entitySchema, associatedDataMutation);
			case SetEntityScopeMutation setEntityScopeMutation ->
				updateEntityScope(entitySchema, setEntityScopeMutation);
			default ->
				// SHOULD NOT EVER HAPPEN
				throw new GenericEvitaInternalError("Unknown mutation: " + localMutation.getClass());
		}
	}

	/**
	 * Assigns missing reference IDs and sorts the reference storage container. Loads the reference container
	 * on a scope change so counterpart propagation can also examine references untouched by the upsert.
	 */
	@Override
	public void finishLocalMutationExecutionPhase() {
		if (this.referencesStorageContainer != null) {
			getReferenceKeyManager().processAssignedPrimaryKeys(
				this.referencesStorageContainer.assignMissingIdsAndSort(), this.changingExistingEntityScope
			);
		}
		if (!this.scopeOrRemovalPropagated && this.initialEntityScope != this.entityContainer.getScope()) {
			// called for its side effect: it caches the container the scope-change propagation reads
			getReferencesStoragePart(this.entityType, this.entityPrimaryKey);
		}
	}

	/**
	 * Verifies as part of the entity consistency check that the duplicates of every touched target stay
	 * distinguishable by their representative values.
	 *
	 * @throws InvalidMutationException when surviving duplicates have the same representative values
	 */
	private void verifyDistinctDuplicateReferences() {
		if (this.touchedDuplicateReferenceTargets == null || this.entityRemovedEntirely) {
			return;
		}
		final ReferencesStoragePart references = Objects.requireNonNull(this.referencesStorageContainer);
		final EntitySchema schema = this.schemaAccessor.get();
		for (final Entry<String, IntHashSet> touched : this.touchedDuplicateReferenceTargets.entrySet()) {
			final String referenceName = touched.getKey();
			final RepresentativeAttributeDefinition definition =
				schema.getReferenceOrThrowException(referenceName).getRepresentativeAttributeDefinition();
			for (final IntCursor target : touched.getValue()) {
				verifyDistinctDuplicates(references, referenceName, target.value, definition);
			}
		}
	}

	/**
	 * Checks one target's sorted run, creating representative keys only after finding a second living row.
	 *
	 * @param references the owner's reference storage part
	 * @param referenceName the name of the touched reference
	 * @param targetPrimaryKey the primary key of the reference target
	 * @param definition the representative attributes of this reference name
	 * @throws InvalidMutationException when two living rows have equal representative keys
	 */
	private static void verifyDistinctDuplicates(
		@Nonnull ReferencesStoragePart references,
		@Nonnull String referenceName,
		int targetPrimaryKey,
		@Nonnull RepresentativeAttributeDefinition definition
	) {
		final Reference[] rows = references.getReferences();
		Reference firstLiveRow = null;
		Set<RepresentativeReferenceKey> keys = null;
		for (int i = references.findReferenceGroupStart(referenceName, targetPrimaryKey); i < rows.length; i++) {
			final Reference row = rows[i];
			final ReferenceKey referenceKey = row.getReferenceKey();
			if (referenceKey.primaryKey() != targetPrimaryKey || !referenceKey.referenceName().equals(referenceName)) {
				break;
			}
			if (!row.exists()) {
				continue;
			}
			if (firstLiveRow == null) {
				firstLiveRow = row;
				continue;
			}
			if (keys == null) {
				keys = CollectionUtils.createHashSet(4);
				keys.add(new RepresentativeReferenceKey(
					firstLiveRow.getReferenceKey(), definition.getRepresentativeValues(firstLiveRow)
				));
			}
			final RepresentativeReferenceKey key = new RepresentativeReferenceKey(
				referenceKey, definition.getRepresentativeValues(row)
			);
			if (!keys.add(key)) {
				throw new InvalidMutationException(
					"Reference `" + key.referenceName() + "` to target " + key.primaryKey() +
						" has indistinguishable duplicates with representative attributes " +
						Arrays.deepToString(key.representativeAttributeValues()) + "."
				);
			}
		}
	}

	@Override
	public void commit() {
		if (this.entityRemovedEntirely) {
			this.entityContainer.markForRemoval();
		}

		final BiConsumer<Long, StoragePart> remover = this.trapChanges ?
			(catalogVersion, part) -> this.dataStoreUpdater.trapRemoveByPrimaryKey(
				catalogVersion,
				part.getStoragePartPKOrElseThrowException(),
				part.getClass()
			)
			: (catalogVersion, part) -> this.dataStoreUpdater.removeByPrimaryKey(
			catalogVersion,
			part.getStoragePartPKOrElseThrowException(),
			part.getClass()
		);
		final BiConsumer<Long, StoragePart> updater = this.trapChanges ?
			this.dataStoreUpdater::trapUpdate : this.dataStoreUpdater::update;
		// now store all dirty containers
		for (final EntityStoragePart part : getChangedEntityStorageParts()) {
			if (part.isEmpty()) {
				remover.accept(this.catalogVersion, part);
			} else {
				Assert.isPremiseValid(
					!this.entityRemovedEntirely,
					"Only removal operations are expected to happen!"
				);
				updater.accept(this.catalogVersion, part);
			}
		}
	}

	@Override
	public void verifyConsistency() {
		if (!this.entityRemovedEntirely) {
			verifyDistinctDuplicateReferences();
			if (this.entityContainer.isNew()) {
				verifyMandatoryAssociatedData(this.entityContainer);
				verifyReferenceCardinalities(this.referencesStorageContainer);
			} else {
				verifyRemovedMandatoryAssociatedData();
				ofNullable(this.referencesStorageContainer)
					.filter(ReferencesStoragePart::isDirty)
					.ifPresent(this::verifyReferenceCardinalities);
			}
			if (this.touchedPriceKeys != null || this.priceInnerRecordHandlingChanged) {
				verifyPricesNotAmbiguous();
			}
		}
	}

	/**
	 * Verifies that no price this mutation set touched competes with another price of the entity for the price for
	 * sale: two existing prices of one group - one inner record (any inner record when the entity has no inner record
	 * handling) in one price list and currency - must not be valid at a common moment. The raw mutations of the
	 * external APIs and of the Java client reach the server without passing a builder, so the server applies the check
	 * the entity builders apply ({@link PriceAmbiguityVerifier}) to the end state of the mutation set, where a removal
	 * and an upsert of the same set are already combined.
	 *
	 * Only pairs with a touched price are checked, so an entity that already holds an ambiguous pair stays updatable
	 * as long as the pair is left alone. A change of the inner record handling touches every price. Which prices are
	 * touched is decided mutation by mutation ({@link #touchedPriceKeys}, {@link #priceInnerRecordHandlingChanged}),
	 * not against the state before the set: a price removed and set again unchanged, or a handling changed and
	 * restored, within one set still counts, whereas an entity builder cancels such a pair out before it sends its
	 * mutations. The prices are taken from the prices part this executor already holds - the part was loaded by the
	 * first price mutation - so the check reads nothing from the storage. For `k` touched prices of an entity with
	 * `n` prices it costs `O(k log k)` comparisons to sort the touched prices and `O(n log k)` comparisons to look up
	 * the touched neighbour of every price, whatever the number of prices in one group - `O(n log n)` when all prices
	 * are touched, as in a bulk insert or a change of the inner record handling. It allocates an array of `k`
	 * references - of `n` when the handling changed - and the temporary array the sort may need.
	 *
	 * @throws AmbiguousPriceException when a touched price competes with another price of the entity
	 */
	private void verifyPricesNotAmbiguous() {
		final PricesStoragePart pricesPart = this.pricesContainer;
		if (pricesPart == null) {
			return;
		}
		final PriceWithInternalIds[] prices = pricesPart.getPrices();
		// collect the touched prices that exist in the end state
		final PriceContract[] touched;
		int touchedCount = 0;
		if (this.priceInnerRecordHandlingChanged) {
			touched = new PriceContract[prices.length];
			for (final PriceWithInternalIds price : prices) {
				if (price.exists()) {
					touched[touchedCount++] = price;
				}
			}
		} else {
			final List<PriceKey> touchedKeys = Objects.requireNonNull(this.touchedPriceKeys);
			touched = new PriceContract[touchedKeys.size()];
			for (final PriceKey touchedKey : touchedKeys) {
				final PriceWithInternalIds price = pricesPart.getPriceByKey(touchedKey);
				if (price != null && price.exists()) {
					touched[touchedCount++] = price;
				}
			}
		}
		PriceAmbiguityVerifier.verifyPricesNotAmbiguous(
			prices, prices.length, touched, touchedCount, pricesPart.getPriceInnerRecordHandling()
		);
	}

	/**
	 * Derives implicit work for the current batch. Scope and full removal are executor-wide transitions.
	 * Explicit reference removals are propagated from the original scope before scope changes recreate counterparts.
	 *
	 * @param inputMutations           local mutations that identify the batch's touched references, including a
	 *                                 self insert already fulfilled by the preceding implicit local batch
	 * @param implicitMutationBehavior the behaviors requested for this batch
	 * @return local and external implicit mutations
	 */
	@Nonnull
	@Override
	public ImplicitMutations popImplicitMutations(
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutationBehavior
	) {
		// apply entity consistency checks and returns list of mutations that needs to be also applied in order
		// maintain entity consistent (i.e. init default values).
		final MutationCollector mutationCollector = new MutationCollector();
		final Scope targetEntityScope = this.entityContainer.getScope();
		if (this.entityContainer.isNew() && !this.entityRemovedEntirely) {
			// we need to check entire entity
			final List<Object> missingMandatedAttributes = new LinkedList<>();
			if (implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_ATTRIBUTES)) {
				verifyMandatoryAttributes(this.entityContainer, missingMandatedAttributes, true, true, mutationCollector);
			}
			if (implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_REFLECTED_REFERENCES)) {
				insertReflectedReferences(
					this.entityPrimaryKey, targetEntityScope, targetEntityScope,
					this.referencesStorageContainer, missingMandatedAttributes, mutationCollector,
					EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
				);
			}
			if (implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)) {
				verifyReferenceAttributes(
					targetEntityScope, this.entityContainer, this.referencesStorageContainer,
					inputMutations, missingMandatedAttributes, mutationCollector,
					implicitMutationBehavior, true
				);
			}

			if (!missingMandatedAttributes.isEmpty()) {
				throw new MandatoryAttributesNotProvidedException(this.schemaAccessor.get().getName(), missingMandatedAttributes);
			}
		} else {
			if (this.entityRemovedEntirely) {
				if (!this.scopeOrRemovalPropagated && this.initialReferencesStorageContainer != null) {
					this.scopeOrRemovalPropagated = true;
					propagateReferencesToEntangledEntities(
						this.entityPrimaryKey,
						this.initialEntityScope,
						targetEntityScope,
						this.catalogSchemaAccessor.get(),
						this.schemaAccessor.get(),
						this.initialReferencesStorageContainer,
						CreateMode.REMOVE_ALL_EXISTING,
						mutationCollector,
						EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
					);
				}
			} else {
				// check mandatory attributes
				final List<Object> missingMandatedAttributes = new LinkedList<>();
				// we need to check only changed parts
				if (implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_ATTRIBUTES)) {
					// null-safe dirty checks (avoid Optional + a per-entity stream().anyMatch)
					final boolean globalAttributesDirty = this.globalAttributesStorageContainer != null
						&& this.globalAttributesStorageContainer.isDirty();
					boolean localizedAttributesDirty = false;
					if (this.languageSpecificAttributesContainer != null) {
						for (final AttributesStoragePart part : this.languageSpecificAttributesContainer.values()) {
							if (part.isDirty()) {
								localizedAttributesDirty = true;
								break;
							}
						}
					}
					verifyMandatoryAttributes(
						this.entityContainer,
						missingMandatedAttributes,
						globalAttributesDirty,
						localizedAttributesDirty,
						mutationCollector
					);
				}

				final boolean scopeChanged = this.initialEntityScope != targetEntityScope;
				if (scopeChanged && !this.scopeOrRemovalPropagated) {
					this.scopeOrRemovalPropagated = true;
					// explicit removals propagate from the original scope first, and replacement mirrors are paired
					// with their primaries; the generic cleanup below reads the in-flight references, where a retired
					// row is already dropped
					if (this.changingExistingEntityScope && getReferenceKeyManager().hasScopeRetirements() &&
						implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_REFLECTED_REFERENCES)) {
						verifyReflectedReferences(
							this.entityPrimaryKey, this.initialEntityScope, targetEntityScope,
							inputMutations, mutationCollector,
							EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
						);
						if (getReferenceKeyManager().hasScopeRetiredMirror()) {
							propagateMirrorReplacements(inputMutations, targetEntityScope, mutationCollector);
						}
					}
					// we need to drop all reflected references in old scope
					final ReferencesStoragePart theReferenceStorageContainer =
						getCachedReferenceStorageContainer(this.entityPrimaryKey);
					if (theReferenceStorageContainer != null) {
						propagateReferencesToEntangledEntities(
							this.entityPrimaryKey,
							this.initialEntityScope,
							targetEntityScope,
							this.catalogSchemaAccessor.get(),
							this.schemaAccessor.get(),
							theReferenceStorageContainer,
							CreateMode.REMOVE_NON_INDEXED,
							mutationCollector,
							EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
						);
					}
					// and insert new reflected references in new scope
					insertReflectedReferences(
						this.entityPrimaryKey, this.initialEntityScope, targetEntityScope,
						this.referencesStorageContainer, List.of(), mutationCollector,
						EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
					);
				} else if (!scopeChanged && this.referencesStorageContainer != null
					&& this.referencesStorageContainer.isDirty()
					&& implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_REFLECTED_REFERENCES)) {
					// Same-scope reflection needs a dirty reference part and an insert or removal in the batch.
					verifyReflectedReferences(
						this.entityPrimaryKey, this.initialEntityScope, targetEntityScope,
						inputMutations, mutationCollector,
						EnumSet.of(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)
					);
				}
				if (implicitMutationBehavior.contains(ImplicitMutationBehavior.GENERATE_REFERENCE_ATTRIBUTES)) {
					// Attribute verification also runs when an entity locale is added with a clean or unloaded part.
					verifyReferenceAttributes(
						targetEntityScope,
						this.entityContainer,
						selectReferencesToVerify(
							this.referencesStorageContainer != null && this.referencesStorageContainer.isDirty()
						),
						inputMutations,
						missingMandatedAttributes,
						mutationCollector,
						implicitMutationBehavior,
						false
					);
				}

				if (!missingMandatedAttributes.isEmpty()) {
					throw new MandatoryAttributesNotProvidedException(this.schemaAccessor.get().getName(), missingMandatedAttributes);
				}
			}
		}
		if (this.changingExistingEntityScope) {
			getReferenceKeyManager().clearDeferredMirrorAttributeChecks();
		}
		return mutationCollector.toImplicitMutations();
	}

	@Override
	public void registerAssignedPriceId(int entityPrimaryKey, @Nonnull PriceKey priceKey, int internalPriceId) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		if (this.assignedInternalPriceIdIndex == null) {
			this.assignedInternalPriceIdIndex = CollectionUtils.createHashMap(16);
		}
		this.assignedInternalPriceIdIndex.compute(
			priceKey,
			(thePriceKey, existingInternalPriceId) -> {
				Assert.isPremiseValid(
					existingInternalPriceId == null || existingInternalPriceId == internalPriceId,
					"Attempt to change already assigned price id!"
				);
				return internalPriceId;
			}
		);
	}

	@Nonnull
	@Override
	public OptionalInt findExistingInternalId(
		@Nonnull String entityType, int entityPrimaryKey, @Nonnull PriceKey priceKey
	) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		Integer internalPriceId = this.assignedInternalPriceIdIndex == null
			? null : this.assignedInternalPriceIdIndex.get(priceKey);
		if (internalPriceId == null) {
			final PricesStoragePart priceStorageContainer = getPriceStoragePart(entityType, entityPrimaryKey);
			return priceStorageContainer.findExistingInternalIds(priceKey);
		} else {
			return OptionalInt.of(internalPriceId);
		}
	}

	@Nonnull
	public LocaleWithScope[] getAddedLocales() {
		if (this.addedLocales == null) {
			return EMPTY_LOCALE_WITH_SCOPES;
		} else {
			final LocaleWithScope[] localeWithScopes = new LocaleWithScope[this.addedLocales.size()];
			int i = 0;
			for (Entry<Locale, EnumSet<LocaleScope>> entry : this.addedLocales.entrySet()) {
				localeWithScopes[i++] = new LocaleWithScope(entry.getKey(), entry.getValue());
			}
			return localeWithScopes;
		}
	}

	@Nonnull
	public LocaleWithScope[] getRemovedLocales() {
		if (this.removedLocales == null) {
			return EMPTY_LOCALE_WITH_SCOPES;
		} else {
			final LocaleWithScope[] localeWithScopes = new LocaleWithScope[this.removedLocales.size()];
			int i = 0;
			for (Entry<Locale, EnumSet<LocaleScope>> entry : this.removedLocales.entrySet()) {
				localeWithScopes[i++] = new LocaleWithScope(entry.getKey(), entry.getValue());
			}
			return localeWithScopes;
		}
	}

	/**
	 * {@inheritDoc}
	 *
	 * An entity of the same type that the root mutation mutates too is answered by its own executor, found through the
	 * {@link InFlightEntityAccessorLookup}. Any other entity is answered by an {@link OtherEntityAccessor} reading
	 * through this executor, whose reads of other entities ask the same lookup first and go to the data store reader
	 * otherwise. The entity this executor mutates is answered by this executor itself.
	 */
	@Nonnull
	@Override
	public WritableEntityStorageContainerAccessor getAccessorOfOtherEntity(int entityPrimaryKey) {
		if (entityPrimaryKey == this.entityPrimaryKey) {
			return this;
		}
		final WritableEntityStorageContainerAccessor inFlightAccessor =
			this.inFlightAccessorLookup.findInFlightAccessor(this.entityType, entityPrimaryKey);
		return inFlightAccessor == null ? new OtherEntityAccessor(this) : inFlightAccessor;
	}

	@Override
	public boolean isOtherEntityInFlight(int entityPrimaryKey) {
		return entityPrimaryKey == this.entityPrimaryKey ||
			this.inFlightAccessorLookup.findInFlightAccessor(this.entityType, entityPrimaryKey) != null;
	}

	/**
	 * Retrieves all entity storage parts from various containers and assemblages them into an array.
	 * Method is used when the caller needs to return updated entity as its result. In such situation, we collect all
	 * already fetched / updated parts and enrich them with the missing ones and reconstructs the body of the updated
	 * entity.
	 *
	 * @return an array of {@link EntityStoragePart} consisting of the entity container,
	 * global attributes storage container, language-specific attributes container,
	 * prices container, references storage container, and associated data containers.
	 */
	@Nonnull
	public EntityStoragePart[] getEntityStorageParts() {
		// allocation-optimized assembly (avoids the nested Stream.of/flatMap pipeline)
		final List<EntityStoragePart> parts = new ArrayList<>(8);
		addIfNonNull(parts, this.entityContainer);
		addIfNonNull(parts, this.globalAttributesStorageContainer);
		if (this.languageSpecificAttributesContainer != null) {
			for (final AttributesStoragePart part : this.languageSpecificAttributesContainer.values()) {
				addIfNonNull(parts, part);
			}
		}
		addIfNonNull(parts, this.pricesContainer);
		addIfNonNull(parts, this.referencesStorageContainer);
		if (this.associatedDataContainers != null) {
			for (final AssociatedDataStoragePart part : this.associatedDataContainers.values()) {
				addIfNonNull(parts, part);
			}
		}
		return parts.toArray(EntityStoragePart[]::new);
	}

	/**
	 * Asks the data store buffer to journal the content of every part this executor already holds, for the savepoint
	 * that has just opened around its root mutation. Must be called right after that savepoint opens and before any
	 * mutation is applied.
	 *
	 * The constructor fetches the entity body before the collector opens the bracket, so that read could not record
	 * anything. When the body is trapped in the buffer — an earlier nested mutation in the same flush window or
	 * transaction touched this entity — this executor holds the very instance the buffer keeps and is about to mutate
	 * it in place; without this call a failed mutation would leave its writes in it. Every held part is walked, not
	 * only the body, so a part a future constructor fetches eagerly stays covered. Parts without an assigned primary
	 * key were never stored, so they cannot be trapped and are skipped.
	 *
	 * Both preconditions are asserted, because breaking either fails silently otherwise: called before the savepoint
	 * opens, the call journals nothing and the hole is back; called after a mutation, it journals the mutated content
	 * as the pre-image and the rollback restores the wrong state.
	 *
	 * @throws GenericEvitaInternalError when no savepoint is open, or when a mutation has already been applied
	 */
	public void journalPartsHeldBeforeSavepoint() {
		Assert.isPremiseValid(
			isSavepointOpen(),
			"Parts held before the savepoint can only be journalled while the savepoint is open!"
		);
		Assert.isPremiseValid(
			!this.mutationApplied,
			"Parts held before the savepoint must be journalled before the first mutation is applied!"
		);
		journalTrappedContentIfHeld(this.entityContainer);
		journalTrappedContentIfHeld(this.globalAttributesStorageContainer);
		if (this.languageSpecificAttributesContainer != null) {
			for (final AttributesStoragePart part : this.languageSpecificAttributesContainer.values()) {
				journalTrappedContentIfHeld(part);
			}
		}
		journalTrappedContentIfHeld(this.pricesContainer);
		journalTrappedContentIfHeld(this.referencesStorageContainer);
		if (this.associatedDataContainers != null) {
			for (final AssociatedDataStoragePart part : this.associatedDataContainers.values()) {
				journalTrappedContentIfHeld(part);
			}
		}
	}

	/**
	 * Returns whether a savepoint brackets the current root mutation: the transactional one when a transaction is
	 * bound to this thread, the warm-up one otherwise. The collector opens exactly one of the two.
	 *
	 * @return `true` when either kind of savepoint is open on this thread
	 */
	private static boolean isSavepointOpen() {
		final TransactionalLayerMaintainer maintainer = Transaction.getTransactionalLayerMaintainer();
		return maintainer == null ? WarmUpSavepoint.getIfOpen() != null : maintainer.isSavepointOpen();
	}

	/**
	 * Journals the trapped content of `part` (see {@link #journalPartsHeldBeforeSavepoint()}) when it is held and has
	 * an assigned primary key.
	 *
	 * @param part the held part, or `null` when this executor does not hold one
	 */
	private void journalTrappedContentIfHeld(@Nullable EntityStoragePart part) {
		if (part != null) {
			final Long primaryKey = part.getStoragePartPK();
			if (primaryKey != null) {
				this.dataStoreUpdater.journalTrappedContent(primaryKey, part.getClass());
			}
		}
	}

	/**
	 * Adds the given storage part to the target list when it is not {@code null}.
	 *
	 * @param target the list to add the part to
	 * @param part   the storage part to add, may be {@code null}
	 */
	private static void addIfNonNull(@Nonnull List<EntityStoragePart> target, @Nullable EntityStoragePart part) {
		if (part != null) {
			target.add(part);
		}
	}

	/**
	 * Returns all entity storage parts that have been changed during the mutation process and fetches all missing
	 * storage parts from persistent storage so that full entity body can be reconstructed.
	 *
	 * @return an array of {@link EntityStoragePart} consisting of the entity container,
	 */
	@Nonnull
	public EntityStoragePart[] getAllEntityStorageParts() {
		final EntityBodyStoragePart entityStorageContainer = getEntityStorageContainer();
		// allocation-optimized assembly (avoids the nested Stream.of/flatMap pipeline); each branch
		// resolves to a non-null part (cached value or freshly fetched/created), so no null filtering
		final List<EntityStoragePart> parts = new ArrayList<>(16);
		parts.add(entityStorageContainer);
		parts.add(
			this.globalAttributesStorageContainer != null
				? this.globalAttributesStorageContainer
				: getAttributeStoragePart(this.entityType, this.entityPrimaryKey)
		);
		for (final Locale locale : entityStorageContainer.getAttributeLocales()) {
			final AttributesStoragePart cached = this.languageSpecificAttributesContainer == null
				? null : this.languageSpecificAttributesContainer.get(locale);
			parts.add(cached != null ? cached : getAttributeStoragePart(this.entityType, this.entityPrimaryKey, locale));
		}
		if (getEntitySchema().isWithPrice()) {
			parts.add(
				this.pricesContainer != null
					? this.pricesContainer
					: getPriceStoragePart(this.entityType, this.entityPrimaryKey)
			);
		}
		parts.add(
			this.referencesStorageContainer != null
				? this.referencesStorageContainer
				: getReferencesStoragePart(this.entityType, this.entityPrimaryKey)
		);
		for (final AssociatedDataKey associatedDataKey : entityStorageContainer.getAssociatedDataKeys()) {
			final AssociatedDataStoragePart cached = this.associatedDataContainers == null
				? null : this.associatedDataContainers.get(associatedDataKey);
			parts.add(
				cached != null
					? cached
					: getAssociatedDataStoragePart(this.entityType, this.entityPrimaryKey, associatedDataKey)
			);
		}
		return parts.toArray(EntityStoragePart[]::new);
	}

	/**
	 * Returns entity primary key of the updated container.
	 *
	 * @return entity primary key
	 */
	public int getEntityPrimaryKey() {
		return this.entityPrimaryKey;
	}

	/**
	 * Retrieves the list of primary keys that have been assigned.
	 *
	 * @return a map of old {@link ReferenceKey} which has been replaced with new {@link ReferenceKey} with
	 *         assigned internal primary key.
	 */
	@Nonnull
	public Map<ComparableReferenceKey, ReferenceKey> getAssignedPrimaryKeys() {
		return this.referenceKeyManager == null ?
			Collections.emptyMap() : this.referenceKeyManager.getAssignedPrimaryKeys();
	}

	/**
	 * Retrieves the type of the entity.
	 *
	 * @return the entity type as a non-null string.
	 */
	@Nonnull
	public String getEntityType() {
		return this.entityType;
	}

	/**
	 * Retrieves the entity schema using the schema accessor.
	 *
	 * @return EntitySchema object representing the schema.
	 */
	@Nonnull
	public EntitySchema getEntitySchema() {
		return this.schemaAccessor.get();
	}

	/**
	 * Retrieves the cached entity storage container associated with the specified entity primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the storage container is being retrieved.
	 *                         Must match the primary key of the current instance.
	 * @return the cached entity storage container if it exists, or null if no container is found.
	 */
	@Nullable
	private EntityBodyStoragePart getCachedEntityStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return this.entityContainer;
	}

	/**
	 * Caches the provided entity storage container for the specified entity primary key.
	 * The method validates that the given primary key matches the expected key
	 * before caching the provided entity storage part.
	 *
	 * @param entityPrimaryKey the primary key of the entity that must match the expected key
	 * @param entityStorageContainer the storage container object to be cached
	 * @return the cached entity storage container
	 */
	@Nonnull
	private EntityBodyStoragePart cacheEntityStorageContainer(
		int entityPrimaryKey, @Nonnull EntityBodyStoragePart entityStorageContainer
	) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		this.entityContainer = entityStorageContainer;
		this.initialEntityScope = entityStorageContainer.getScope();
		return this.entityContainer;
	}

	/**
	 * Retrieves the cached attribute storage container for the specified entity primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the cached attribute storage container is requested
	 * @return the cached attribute storage container, or null if it is not available
	 */
	@Nullable
	private AttributesStoragePart getCachedAttributeStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return this.globalAttributesStorageContainer;
	}

	/**
	 * Caches the provided AttributesStoragePart for the specified entity primary key and updates
	 * the global attributes storage container.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the attributes
	 *                         storage container is being cached; must match the current
	 *                         entity primary key
	 * @param attributesStorageContainer the AttributesStoragePart to be cached; must not be null
	 * @return the updated global attributes storage container
	 */
	@Nonnull
	private AttributesStoragePart cacheAttributeStorageContainer(
		int entityPrimaryKey,
		@Nonnull AttributesStoragePart attributesStorageContainer
	) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		this.globalAttributesStorageContainer = attributesStorageContainer;
		return this.globalAttributesStorageContainer;
	}

	/**
	 * Retrieves the cached container for storing localized attributes mapped by their respective locales,
	 * or creates it if it does not already exist. Ensures that the operation is performed for the correct entity
	 * identified by the provided primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the localized
	 *                         attributes storage container is required.
	 *                         It must match the primary key of the current object, otherwise, an assertion will fail.
	 * @return a map where the key is the locale and the value is the corresponding {@link AttributesStoragePart}
	 *         for storing the localized attributes.
	 */
	@Nonnull
	private Map<Locale, AttributesStoragePart> getOrCreateCachedLocalizedAttributesStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return ofNullable(this.languageSpecificAttributesContainer)
			.orElseGet(() -> {
				// when not available lazily instantiate it
				this.languageSpecificAttributesContainer =
					CollectionUtils.createHashMap(this.getEntitySchema().getLocales().size());
				return this.languageSpecificAttributesContainer;
			});
	}

	/**
	 * Retrieves the cached container mapping associated data keys to their corresponding storage parts
	 * for the specified entity primary key. If the container does not already exist, it will be created
	 * and cached internally.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the associated data storage container
	 *                         is being retrieved or created; must match the expected entity primary key
	 * @return a map linking {@link AssociatedDataKey} to {@link AssociatedDataStoragePart}, representing the
	 *         cached storage container for associated data
	 * @throws IllegalArgumentException if the provided entity primary key does not match the expected value
	 */
	@Nonnull
	private Map<AssociatedDataKey, AssociatedDataStoragePart>
		getOrCreateCachedAssociatedDataStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return ofNullable(this.associatedDataContainers)
			.orElseGet(() -> {
				// when not available lazily instantiate it
				this.associatedDataContainers = new LinkedHashMap<>(this.getEntitySchema().getAssociatedData().size());
				return this.associatedDataContainers;
			});
	}

	/**
	 * Retrieves the cached reference storage container for the specified entity primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the cached reference storage container is retrieved
	 * @return the cached ReferencesStoragePart instance if available; otherwise, null
	 */
	@Nullable
	private ReferencesStoragePart getCachedReferenceStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return this.referencesStorageContainer;
	}

	/**
	 * Caches the provided ReferencesStoragePart container for the given entity primary key.
	 * If the entity has been marked as removed entirely, this method ensures that the initial
	 * state of the references storage container is preserved by creating a copy of the current state.
	 *
	 * @param entityPrimaryKey the primary key of the entity, which must match the expected primary key.
	 * @param referencesStorageContainer the ReferencesStoragePart to be cached for the entity.
	 * @return the cached ReferencesStoragePart container.
	 * @throws IllegalArgumentException if the provided entityPrimaryKey does not match
	 *         the expected entityPrimaryKey.
	 */
	@Nonnull
	private ReferencesStoragePart cacheReferencesStorageContainer(
		int entityPrimaryKey,
		@Nonnull ReferencesStoragePart referencesStorageContainer
	) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		this.referencesStorageContainer = referencesStorageContainer;
		if (this.entityRemovedEntirely) {
			// when the entity is being removed we need to keep the initial state of references
			// in order to correctly propagate reflected references removal
			//
			// the copy below is built through the constructor that means "complete", so a narrowed source would come
			// out the other side claiming a completeness it does not have - and this copy is exactly what decides
			// which reflected counterparts get removed. Removal genuinely needs every reference of the entity, so
			// the demand is stated here rather than laundered away.
			Assert.isPremiseValid(
				referencesStorageContainer.isComplete(),
				() -> new GenericEvitaInternalError(
					"References of entity with primary key " + this.entityPrimaryKey + " were decoded only for " +
						referencesStorageContainer.getDecodeCoverage() + " and cannot drive its removal - the " +
						"references that were never decoded would keep their reflected counterparts!"
				)
			);
			this.initialReferencesStorageContainer = new ReferencesStoragePart(
				referencesStorageContainer.getEntityPrimaryKey(),
				referencesStorageContainer.getLastUsedPrimaryKey(),
				Arrays.copyOf(referencesStorageContainer.getReferences(), referencesStorageContainer.getReferences().length),
				referencesStorageContainer.sizeInBytes().orElse(-1)
			);
		}
		return this.referencesStorageContainer;
	}

	/**
	 * Retrieves the cached prices storage container for the specified entity primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity for which the prices storage container is being accessed
	 * @return the cached {@code PricesStoragePart} corresponding to the specified entity primary key,
	 *         or {@code null} if none exists
	 */
	@Nullable
	private PricesStoragePart getCachedPricesStorageContainer(int entityPrimaryKey) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		return this.pricesContainer;
	}

	/**
	 * Caches the given PricesStoragePart associated with the provided entity primary key.
	 *
	 * @param entityPrimaryKey the primary key of the entity, must match the existing primary key of this object
	 * @param pricesStorageContainer the PricesStoragePart to be cached, must not be null
	 * @return the cached PricesStoragePart
	 */
	@Nonnull
	private PricesStoragePart cachePricesStorageContainer(
		int entityPrimaryKey, @Nonnull PricesStoragePart pricesStorageContainer
	) {
		Assert.isPremiseValid(entityPrimaryKey == this.entityPrimaryKey, ERROR_SAME_KEY_EXPECTED);
		this.pricesContainer = pricesStorageContainer;
		return this.pricesContainer;
	}

	/**
	 * Method processes all mutations that targets entity attributes - e.g. {@link AttributeMutation} and updates
	 * information about entity language accordingly.
	 */
	void recomputeLanguageOnAttributeUpdate(@Nonnull AttributeMutation attributeMutation) {
		final AttributeKey affectedAttribute = attributeMutation.getAttributeKey();

		switch (attributeMutation) {
			case UpsertAttributeMutation __ -> {
				final Locale locale = affectedAttribute.locale();
				if (locale != null) {
					final EntityBodyStoragePart ebsp = getEntityStoragePart(
						this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST
					);
					final LocaleModificationResult localeModificationResult = ebsp.addAttributeLocale(locale);
					if (localeModificationResult.anyChangeOccurred()) {
						this.localesIdentityHash++;
						final EnumSet<LocaleScope> scopesAffected = EnumSet.noneOf(LocaleScope.class);
						if (localeModificationResult.attributeLocalesChanged()) {
							scopesAffected.add(LocaleScope.ATTRIBUTE);
						}
						if (localeModificationResult.entityLocalesChanged()) {
							scopesAffected.add(LocaleScope.ENTITY);
						}
						registerAddedLocale(locale, scopesAffected);
					}
				}
			}
			case RemoveAttributeMutation __ -> {
				final Locale locale = affectedAttribute.locale();
				if (locale != null) {
					final AttributesStoragePart attributeStoragePart = getAttributeStoragePart(
						this.entityType, this.entityPrimaryKey, locale
					);
					final ReferencesStoragePart referencesStoragePart =
						getReferencesStoragePart(this.entityType, this.entityPrimaryKey);

					if (attributeStoragePart.isEmpty() && !referencesStoragePart.isLocalePresent(locale)) {
						final EntityBodyStoragePart ebsp = getEntityStoragePart(
							this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST
						);
						final LocaleModificationResult localeModificationResult = ebsp.removeAttributeLocale(locale);
						if (localeModificationResult.anyChangeOccurred()) {
							this.localesIdentityHash++;
							final EnumSet<LocaleScope> scopesAffected = EnumSet.noneOf(LocaleScope.class);
							if (localeModificationResult.attributeLocalesChanged()) {
								scopesAffected.add(LocaleScope.ATTRIBUTE);
							}
							if (localeModificationResult.entityLocalesChanged()) {
								scopesAffected.add(LocaleScope.ENTITY);
							}
							registerRemovedLocale(locale, scopesAffected);
						}
					}
				}
			}
			case ApplyDeltaAttributeMutation<?> __ -> {
				// DO NOTHING
			}
			default ->
				// SHOULD NOT EVER HAPPEN
				throw new GenericEvitaInternalError("Unknown mutation: " + attributeMutation.getClass());
		}
	}

	/**
	 * Verifies the presence of mandatory attributes in an entity and applies default values if missing and allowed.
	 * If mandatory attributes are missing and default values cannot be applied, they are added
	 * to the list of missing attributes.
	 *
	 * @param entityStorageContainer the container holding the entity's attribute storage and metadata
	 * @param missingMandatedAttributes a list to which any missing mandatory attributes will be added
	 * @param checkGlobal if true, global attributes will be checked for mandatory requirements
	 * @param checkLocalized if true, localized attributes will be checked for mandatory requirements
	 * @param mutationCollector a collector used to gather attribute mutation operations when default values are applied
	 * @throws MandatoryAttributesNotProvidedException if mandatory attributes are missing and cannot be resolved
	 */
	private void verifyMandatoryAttributes(
		@Nonnull EntityBodyStoragePart entityStorageContainer,
		@Nonnull List<Object> missingMandatedAttributes,
		boolean checkGlobal,
		boolean checkLocalized,
		@Nonnull MutationCollector mutationCollector
	) throws MandatoryAttributesNotProvidedException {
		if (!checkGlobal && !checkLocalized) {
			return;
		}
		final EntitySchema entitySchema = this.schemaAccessor.get();
		final Collection<EntityAttributeSchemaContract> nonNullableOrDefaultValueAttributes =
			entitySchema.getNonNullableOrDefaultValueAttributes();
		if (nonNullableOrDefaultValueAttributes.isEmpty()) {
			return;
		}

		final Set<AttributeKey> availableGlobalAttributes = checkGlobal ?
			collectAttributeKeys(this.globalAttributesStorageContainer) : Collections.emptySet();
		final Set<Locale> entityLocales = entityStorageContainer.getLocales();
		final Map<Locale, Set<AttributeKey>> availableLocalizedAttributes;
		if (checkLocalized && !entityLocales.isEmpty()) {
			availableLocalizedAttributes = CollectionUtils.createHashMap(entityLocales.size());
			for (final Locale locale : entityLocales) {
				availableLocalizedAttributes.put(
					locale,
					collectAttributeKeys(getAttributeStoragePart(this.entityType, this.entityPrimaryKey, locale))
				);
			}
		} else {
			availableLocalizedAttributes = Collections.emptyMap();
		}

		final MissingAttributeHandler missingAttributeHandler = (defaultValue, nullable, attributeKey) -> {
			Assert.isPremiseValid(attributeKey != null, "Attribute key must not be null!");
			if (defaultValue == null) {
				if (!nullable) {
					missingMandatedAttributes.add(attributeKey);
				}
			} else {
				mutationCollector.addLocalMutation(
					new UpsertAttributeMutation(attributeKey, defaultValue)
				);
			}
		};

		for (final EntityAttributeSchemaContract attribute : nonNullableOrDefaultValueAttributes) {
			final Serializable defaultValue = attribute.getDefaultValue();
			final boolean nullable = attribute.isNullable();
			if (checkLocalized && attribute.isLocalized()) {
				for (final Locale locale : entityLocales) {
					// canonical key shared by the schema - it is only compared and looked up here
					final AttributeKey attributeKey = attribute.getAttributeKey(locale);
					final Set<AttributeKey> localeAttributes = availableLocalizedAttributes.get(locale);
					if (localeAttributes == null || !localeAttributes.contains(attributeKey)) {
						missingAttributeHandler.accept(defaultValue, nullable, attributeKey);
					}
				}
			} else if (checkGlobal && !attribute.isLocalized()) {
				final AttributeKey attributeKey = attribute.getAttributeKey();
				if (!availableGlobalAttributes.contains(attributeKey)) {
					missingAttributeHandler.accept(defaultValue, nullable, attributeKey);
				}
			}
		}

		// verify that entity retains at least one locale if non-nullable localized attributes exist
		if (checkLocalized && entityLocales.isEmpty()) {
			final List<String> nonNullableLocalizedAttributes = nonNullableOrDefaultValueAttributes.stream()
				.filter(attr -> attr.isLocalized() && !attr.isNullable() && attr.getDefaultValue() == null)
				.map(EntityAttributeSchemaContract::getName)
				.sorted()
				.toList();
			if (!nonNullableLocalizedAttributes.isEmpty()) {
				throw new MandatoryAttributesNotProvidedException(
					"Entity `" + entitySchema.getName() + "` requires at least one locale because it has " +
						"non-nullable localized attributes: " +
						nonNullableLocalizedAttributes.stream()
							.map(name -> "`" + name + "`")
							.collect(Collectors.joining(", ")) + "."
				);
			}
		}
	}

	/**
	 * Method handles situation when new entity is created and fully set up. It:
	 *
	 * 1. creates new implicit references for each:
	 * a) entity reflected reference when there is existing referenced entity with reference counterpart
	 * b) entity reference when there is existing referenced entity with reflected reference counterpart
	 * 2. creates new entity upsert mutations with insert reference for each:
	 * b) entity reflected reference which targets existing referenced entity
	 * b) entity reference which targets existing referenced entity with reflected reference to our entity reference
	 *
	 * @param entityPrimaryKey           the primary key of the entity for which the reflected
	 *                                    references need to be generated
	 * @param sourceEntityScope          the source scope of the entity, must not be null
	 * @param targetEntityScope          the scope of the target entity, must not be null
	 * @param referencesStorageContainer The container for the references storage part
	 *                                   Can be null if there are no references to insert.
	 * @param missingMandatedAttributes  The list of missing mandated attributes.
	 * @param mutationCollector          The collector for mutations.
	 *                                   Cannot be null.
	 * @param implicitMutations          A set of implicit mutation behaviors to be used for
	 *                                    generated external entity mutation.
	 */
	private void insertReflectedReferences(
		int entityPrimaryKey,
		@Nonnull Scope sourceEntityScope,
		@Nonnull Scope targetEntityScope,
		@Nullable ReferencesStoragePart referencesStorageContainer,
		@Nonnull List<Object> missingMandatedAttributes,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations
	) {
		final EntitySchema entitySchema = this.schemaAccessor.get();
		final CatalogSchema catalogSchema = this.catalogSchemaAccessor.get();

		setupReferencesOnEntityCreation(
			entityPrimaryKey,
			referencesStorageContainer,
			targetEntityScope,
			catalogSchema,
			entitySchema,
			missingMandatedAttributes,
			mutationCollector
		);

		if (referencesStorageContainer != null) {
			propagateReferencesToEntangledEntities(
				entityPrimaryKey, sourceEntityScope, targetEntityScope,
				catalogSchema, entitySchema, referencesStorageContainer,
				CreateMode.INSERT_MISSING,
				mutationCollector,
				implicitMutations
			);
		}
	}

	/**
	 * Updates all entities that are entangled with the provided {@link CatalogSchema} and {@link EntitySchema}.
	 *
	 * @param entityPrimaryKey           the primary key of the entity for which the reflected
	 *                                    references need to be generated
	 * @param referencesStorageContainer container with existing references if exists
	 * @param catalogSchema              the catalog schema, must not be null
	 * @param entitySchema               the entity schema, must not be null
	 * @param missingMandatedAttributes  The list of missing mandated attributes.
	 * @param mutationCollector          the collector for mutations, must not be null
	 */
	private void setupReferencesOnEntityCreation(
		int entityPrimaryKey,
		@Nullable ReferencesStoragePart referencesStorageContainer,
		@Nonnull Scope scope,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull List<Object> missingMandatedAttributes,
		@Nonnull MutationCollector mutationCollector
	) {
		// first iterate over all reference schemas in this entity and setup reflections for them
		final Collection<ReferenceSchemaContract> referenceSchemas = entitySchema.getReferences().values();
		for (ReferenceSchemaContract referenceSchema : referenceSchemas) {
			// if the schema is reflected reference, we need to find the target entity and its index
			if (referenceSchema instanceof ReflectedReferenceSchema reflectedReferenceSchema) {
				final String referencedEntityType = referenceSchema.getReferencedEntityType();
				// if the target entity and reference schema exists
				ofNullable(this.dataStoreReaderAccessor.apply(referencedEntityType))
					.ifPresent(
						dataStoreReader -> createAndRegisterReferencePropagationMutation(
							entityPrimaryKey,
							scope,
							catalogSchema,
							reflectedReferenceSchema,
							referencesStorageContainer,
							dataStoreReader,
							mutationCollector,
							(referenceKeys, dsr) -> setupMandatoryAttributes(
								catalogSchema,
								entitySchema,
								missingMandatedAttributes,
								mutationCollector,
								reflectedReferenceSchema,
								referenceKeys,
								dsr
							)
						));
			}
		}
	}

	/**
	 * Configures and processes mandatory attributes for a referenced entity and collects any missing mandated attributes.
	 *
	 * @param catalogSchema             The schema of the catalog to which the entity belongs,
	 *                                   providing context for the reference.
	 * @param entitySchema              The schema of the entity, defining attributes and structure for the given entity.
	 * @param missingMandatedAttributes A list to collect attributes that are identified as
	 *                                  missing based on schema constraints.
	 * @param mutationCollector         A collector to store mutations that need to be applied for processing attributes.
	 * @param referenceSchema           The schema of
	 */
	private void setupMandatoryAttributes(
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull List<Object> missingMandatedAttributes,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull List<ReferenceKey> referenceKeys,
		@Nonnull DataStoreReader referenceIndexDataStoreReader
	) {
		final ReferenceBlock<ReferenceKey> referenceBlock = new ReferenceBlock<>(
			catalogSchema,
			this.entityContainer.getLocales(),
			entitySchema,
			referenceSchema,
			// create a new attribute value provider for the reflected reference
			new ReferencedEntityAttributeValueProvider(
				this.catalogVersion,
				this.entityPrimaryKey,
				referenceKeys,
				referenceIndexDataStoreReader
			)
		);
		referenceKeys.stream()
			.flatMap(referenceKey -> referenceBlock.getAttributeSupplier().apply(referenceKey))
			.forEach(mutationCollector::addLocalMutation);
		// register missing attributes if any
		final Set<AttributeKey> missingRequiredAttributes = referenceBlock.getMissingMandatedAttributes();
		if (!missingRequiredAttributes.isEmpty()) {
			missingMandatedAttributes.addAll(missingRequiredAttributes);
		}
	}

	/**
	 * Collects counterpart changes for explicit reference removals and for insertions within the same scope.
	 * The scope transition already propagates insertions from the remaining rows in the reference storage part.
	 *
	 * @param entityPrimaryKey  The primary key of the entity to verify the reflected references.
	 * @param sourceEntityScope the source scope of the entity, must not be null
	 * @param targetEntityScope the scope of the target entity, must not be null
	 * @param inputMutations    A list of input mutations to verify the reflected references.
	 * @param mutationCollector The mutation collector used to collect the verified reflected references.
	 * @param implicitMutations A set of implicit mutation behaviors to be used for generated external entity mutation.
	 */
	private void verifyReflectedReferences(
		int entityPrimaryKey,
		@Nonnull Scope sourceEntityScope,
		@Nonnull Scope targetEntityScope,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations
	) {
		final CatalogSchema catalogSchema = this.catalogSchemaAccessor.get();
		final EntitySchema entitySchema = this.schemaAccessor.get();
		final IntHashSet processedMutations = new IntHashSet(inputMutations.size());
		for (int i = 0; i < inputMutations.size(); i++) {
			if (!processedMutations.contains(i)) {
				final LocalMutation<?, ?> inputMutation = inputMutations.get(i);
				if (sourceEntityScope == targetEntityScope && inputMutation instanceof InsertReferenceMutation irm) {
					final ReferenceKey referenceKey = irm.getReferenceKey();
					final int currentIndex = i;
					final String thisReferenceName = referenceKey.referenceName();
					propagateReferenceModification(
						entityPrimaryKey, sourceEntityScope, targetEntityScope,
						catalogSchema, entitySchema, thisReferenceName,
						() -> new ReferenceBlock<>(
							catalogSchema,
							this.entityContainer.getLocales(),
							entitySchema,
							entitySchema.getReferenceOrThrowException(thisReferenceName),
							new MutationAttributeValueProvider(
								this.entityPrimaryKey,
								this.getEntitySchema(),
								irm,
								currentIndex,
								processedMutations,
								inputMutations,
								this::translateToAssignedReferenceKey
							)
						),
						mutationCollector,
						CreateMode.INSERT_MISSING,
						implicitMutations
					);
				} else if (inputMutation instanceof RemoveReferenceMutation rrm) {
					final ReferenceKey referenceKey = rrm.getReferenceKey();
					if (sourceEntityScope != targetEntityScope &&
						!this.referenceKeyManager.isScopeRetiredReference(referenceKey)) {
						continue;
					}
					final int currentIndex = i;
					final String thisReferenceName = referenceKey.referenceName();
					propagateReferenceModification(
						entityPrimaryKey, sourceEntityScope, targetEntityScope,
						catalogSchema, entitySchema, thisReferenceName,
						() -> new ReferenceBlock<>(
							catalogSchema,
							this.entityContainer.getLocales(),
							entitySchema,
							entitySchema.getReferenceOrThrowException(thisReferenceName),
							new MutationAttributeValueProvider(
								this.entityPrimaryKey,
								this.getEntitySchema(),
								rrm,
								currentIndex,
								processedMutations,
								inputMutations,
								this::translateToAssignedReferenceKey
							)
						),
						mutationCollector,
						CreateMode.REMOVE_ALL_EXISTING,
						implicitMutations
					);
				}
			}
		}
	}

	/**
	 * Pairs each surviving mirror insertion in a group with an original retirement before scope cleanup.
	 * An explicitly replaced self primary with matching representative values already supplies the primary row.
	 *
	 * @param inputMutations explicit mutations of the scope-changing upsert
	 * @param targetScope scope of the mirror holder after the move
	 * @param mutationCollector collector for primary insertion and attribute mutations
	 */
	private void propagateMirrorReplacements(
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull Scope targetScope,
		@Nonnull MutationCollector mutationCollector
	) {
		final ReferenceKeyManager keyManager = getReferenceKeyManager();
		final CatalogSchema catalogSchema = this.catalogSchemaAccessor.get();
		final EntitySchema entitySchema = this.schemaAccessor.get();
		for (final LocalMutation<?, ?> inputMutation : inputMutations) {
			if (!(inputMutation instanceof InsertReferenceMutation insert)) {
				continue;
			}
			final ReferenceKey submittedKey = insert.getReferenceKey();
			if (!(entitySchema.getReferenceOrThrowException(submittedKey.referenceName())
				instanceof ReflectedReferenceSchema mirrorSchema) ||
				!keyManager.hasScopeRetirementInGroup(submittedKey)) {
				continue;
			}
			final ReferenceKey mirrorKey = keyManager.getAssignedReferenceKey(submittedKey);
			final Reference mirror = this.referencesStorageContainer.findReferenceIncludingDropped(mirrorKey);
			if (mirror == null || mirror.dropped()) {
				continue;
			}
			final String primaryType = mirrorSchema.getReferencedEntityType();
			final int ownerPk = mirrorKey.primaryKey();
			final boolean self = isSelfCounterpart(ownerPk, this.entityPrimaryKey, primaryType);
			final DataStoreReader reader = this.dataStoreReaderAccessor.apply(primaryType);
			final Scope ownerScope;
			if (self) {
				ownerScope = this.initialEntityScope;
			} else if (reader == null) {
				ownerScope = null;
			} else {
				ownerScope = findScopeOfReferencedEntity(reader, ownerPk);
			}
			final ReferenceSchema primarySchema = findCounterpartSchema(catalogSchema, mirrorSchema);
			// the retired pair is judged by the visibility before the move: only a mirror that was maintained there
			// had a pair to replace
			if (ownerScope == null || primarySchema == null ||
				!isRelationMaintained(mirrorSchema, primarySchema, this.initialEntityScope, ownerScope)) {
				continue;
			}
			final ReferenceKey primaryGroup = new ReferenceKey(primarySchema.getName(), this.entityPrimaryKey);
			// a self primary the upsert supplies for the same partition already is the mirror's pair
			final ReferenceContract explicitSelfPrimary = self ?
				findExplicitSelfPrimary(primarySchema, primaryGroup, mirrorSchema, mirror) : null;
			final List<LocalMutation<?, ?>> counterpartMutations = new ArrayList<>();
			final ReferenceKey primaryKey;
			if (explicitSelfPrimary == null) {
				primaryKey = keyManager.newReplacementPrimaryKey(primaryGroup);
				counterpartMutations.add(new InsertReferenceMutation(primaryKey));
				copyReplacementAttributes(
					catalogSchema, entitySchema, mirrorSchema, mirror, primaryKey, counterpartMutations::add
				);
			} else {
				primaryKey = explicitSelfPrimary.getReferenceKey();
			}
			// the replacement itself is judged by the visibility after the move; a mirror the destination does not
			// maintain is discarded by the scope cleanup, so it only needs its attribute check deferred
			if (isRelationMaintained(mirrorSchema, primarySchema, targetScope, self ? targetScope : ownerScope)) {
				keyManager.registerMirrorReplacement(mirrorKey, primaryKey);
				if (explicitSelfPrimary != null) {
					copyReplacementAttributes(
						catalogSchema, entitySchema, primarySchema, explicitSelfPrimary, mirrorKey,
						it -> {
							if (mirrorSchema.getInheritedAttributes().contains(it.getAttributeKey().attributeName())) {
								counterpartMutations.add(it);
							}
						}
					);
					if (!counterpartMutations.isEmpty()) {
						keyManager.deferMirrorAttributeCheck(mirrorKey);
					}
				}
			} else {
				keyManager.deferMirrorAttributeCheck(mirrorKey);
			}
			if (!counterpartMutations.isEmpty()) {
				addCounterpartUpsert(mutationCollector, primaryType, ownerPk, counterpartMutations);
			}
		}
	}

	/**
	 * Finds the self primary whose creation this upsert propagates and that carries the replacement mirror's
	 * representative values. Such a primary already supplies the row the mirror pairs with, so no replacement primary
	 * is generated for it. A primary queued for removal does not qualify.
	 *
	 * @param primarySchema schema of the self primary
	 * @param primaryGroup  name of the self primary and the primary key of this entity
	 * @param mirrorSchema  schema of the replacement mirror
	 * @param mirror        replacement mirror in the in-flight references
	 * @return the matching self primary, or null when the upsert supplies none
	 */
	@Nullable
	private ReferenceContract findExplicitSelfPrimary(
		@Nonnull ReferenceSchema primarySchema,
		@Nonnull ReferenceKey primaryGroup,
		@Nonnull ReflectedReferenceSchema mirrorSchema,
		@Nonnull ReferenceContract mirror
	) {
		final ReferenceKeyManager keyManager = getReferenceKeyManager();
		return this.referencesStorageContainer.findReference(
			primarySchema, primaryGroup,
			mirrorSchema.getRepresentativeAttributeDefinition().getRepresentativeValues(mirror)
		).filter(
			it -> keyManager.isReferenceMarkedForCreationPropagation(it.getReferenceKey()) &&
				!keyManager.isSelfRemovalPending(it.getReferenceKey())
		).orElse(null);
	}

	/**
	 * Uses the regular attribute creation rules and addresses the counterpart by its key in the generated batch.
	 *
	 * @param catalogSchema catalog containing both reference schemas
	 * @param entitySchema schema of the source entity
	 * @param referenceSchema schema of the source reference
	 * @param source in-flight source row containing explicit attribute values
	 * @param counterpartKey key used to address the counterpart in the current batch
	 * @param consumer collects generated attribute mutations
	 */
	private void copyReplacementAttributes(
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull ReferenceContract source,
		@Nonnull ReferenceKey counterpartKey,
		@Nonnull Consumer<ReferenceAttributeMutation> consumer
	) {
		final ReferenceBlock<ReferenceContract> referenceBlock = new ReferenceBlock<>(
			catalogSchema, this.entityContainer.getLocales(), entitySchema, referenceSchema,
			new ReferenceAttributeValueProvider(
				this.entityPrimaryKey, 0, new ReferenceContract[] {source}, referenceSchema.getName()
			)
		);
		referenceBlock.getAttributeSupplier().apply(source.getReferenceKey()).forEach(
			it -> consumer.accept(new ReferenceAttributeMutation(counterpartKey, it.getAttributeMutation()))
		);
	}

	/**
	 * Verifies the applied primary rows and copies their keys to the replacement mirrors. Must run after the
	 * counterpart batches of the upsert have been applied: before that, the premise checks fail because the replacement
	 * primaries do not exist yet.
	 */
	public void finishMirrorReplacements() {
		if (this.referenceKeyManager == null || !this.referenceKeyManager.hasMirrorReplacements()) {
			return;
		}
		final EntitySchema entitySchema = this.schemaAccessor.get();
		final Map<ReferenceKey, ReferenceKey> replacements = this.referenceKeyManager.getMirrorReplacements();
		for (final Entry<ReferenceKey, ReferenceKey> replacement : replacements.entrySet()) {
			final ReferenceKey mirrorKey = replacement.getKey();
			final ReflectedReferenceSchema schema =
				(ReflectedReferenceSchema) entitySchema.getReferenceOrThrowException(mirrorKey.referenceName());
			final ReferenceKey primaryKey = replacement.getValue();
			final String primaryType = schema.getReferencedEntityType();
			final ReferenceKey assignedKey = resolveAssignedPrimaryKey(primaryType, mirrorKey.primaryKey(), primaryKey);
			final ReferencesStoragePart primaries = getReferencesStoragePart(primaryType, mirrorKey.primaryKey());
			Assert.isPremiseValid(
				assignedKey.isKnownInternalPrimaryKey() && containsExactReference(primaries, assignedKey),
				"The replacement primary must exist before its mirror is rekeyed."
			);
			if (this.referenceKeyManager.isScopeRetiredReference(mirrorKey)) {
				final ReferenceKey retiredPrimary = new ReferenceKey(
					primaryKey.referenceName(), primaryKey.primaryKey(), mirrorKey.internalPrimaryKey()
				);
				Assert.isPremiseValid(
					!containsExactReference(primaries, retiredPrimary),
					"The retired primary must be removed before its replacement mirror is rekeyed."
				);
			}
			replacement.setValue(new ReferenceKey(
				mirrorKey.referenceName(), mirrorKey.primaryKey(), assignedKey.internalPrimaryKey()
			));
		}
		this.referencesStorageContainer.replaceReferenceKeys(replacements);
		this.referenceKeyManager.reassignReferenceKeys(replacements);
		this.referenceKeyManager.clearMirrorReplacements();
	}

	/**
	 * Resolves the final key of a replacement primary. A primary that already has a known key keeps it; a generated
	 * replacement primary carries a temporary key until the counterpart batch applies it in the owner's in-flight
	 * executor, which translates it to the assigned one.
	 *
	 * @param primaryType     collection of the entity holding the primary
	 * @param ownerPrimaryKey primary key of the entity holding the primary
	 * @param primaryKey      key the replacement pass registered for the primary
	 * @return the primary's key as assigned in the owner's references
	 */
	@Nonnull
	private ReferenceKey resolveAssignedPrimaryKey(
		@Nonnull String primaryType,
		int ownerPrimaryKey,
		@Nonnull ReferenceKey primaryKey
	) {
		if (primaryKey.isKnownInternalPrimaryKey()) {
			return primaryKey;
		}
		final ContainerizedLocalMutationExecutor primaryExecutor =
			(ContainerizedLocalMutationExecutor) this.inFlightAccessorLookup.findInFlightAccessor(
				primaryType, ownerPrimaryKey
			);
		Assert.notNull(primaryExecutor, "The replacement primary must have been applied.");
		return primaryExecutor.translateToAssignedReferenceKey(new ComparableReferenceKey(primaryKey));
	}

	/**
	 * Translates the provided comparable reference key into its assigned reference key.
	 * If no assigned reference key exists for the provided key, it validates that
	 * the comparable reference key contains a known internal primary key and
	 * returns the original key's reference key.
	 *
	 * @param crk the comparable reference key that is to be translated into an assigned reference key
	 * @return the assigned reference key corresponding to the provided comparable reference key,
	 *         or the original reference key if no assigned key exists
	 */
	@Nonnull
	private ReferenceKey translateToAssignedReferenceKey(@Nonnull ComparableReferenceKey crk) {
		return getReferenceKeyManager().translateToAssignedReferenceKey(crk);
	}

	/**
	 * Propagates references to entangled entities based on the given schema and storage container.
	 * This method relies on the fact that references are ordered by reference key.
	 *
	 * @param entityPrimaryKey           the primary key of the entity, must not be null
	 * @param sourceEntityScope          the source scope of the entity, must not be null
	 * @param targetEntityScope          the scope of the target entity, must not be null
	 * @param catalogSchema              The catalog schema.
	 * @param entitySchema               The entity schema.
	 * @param referencesStorageContainer The container holding references
	 * @param createMode                 the mode of this propagate function - it can either
	 *                                    insert missing references or remove all existing
	 * @param mutationCollector          The mutation collector to accumulate mutations
	 * @param implicitMutations          A set of implicit mutation behaviors to be used for
	 *                                    generated external entity mutation.
	 */
	private void propagateReferencesToEntangledEntities(
		int entityPrimaryKey,
		@Nonnull Scope sourceEntityScope,
		@Nonnull Scope targetEntityScope,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferencesStoragePart referencesStorageContainer,
		@Nonnull CreateMode createMode,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations
	) {
		// we can rely on a fact, that references are ordered by reference key
		String referenceName = null;
		// we need to filter out already discarded references
		final ReferenceContract[] references = referencesStorageContainer.getReferences();

		for (int i = 0; i < references.length; i++) {
			final ReferenceContract reference = references[i];
			// skip dropped references
			if (reference.dropped()) {
				continue;
			}
			final String thisReferenceName = reference.getReferenceName();
			// fast forward to reference with different name
			if (!Objects.equals(thisReferenceName, referenceName)) {
				referenceName = thisReferenceName;
				// setup references
				final int currentIndex = i;
				propagateReferenceModification(
					entityPrimaryKey,
					sourceEntityScope,
					targetEntityScope,
					catalogSchema,
					entitySchema,
					thisReferenceName,
					() -> new ReferenceBlock<>(
						catalogSchema, this.entityContainer.getLocales(), entitySchema,
						entitySchema.getReferenceOrThrowException(thisReferenceName),
						new ReferenceAttributeValueProvider(
							this.entityPrimaryKey, currentIndex, references, thisReferenceName
						)
					),
					mutationCollector,
					createMode,
					implicitMutations
				);
			}
		}
	}

	/**
	 * Propagates reference mutation to the external entity one or more references based on the provided schema
	 * and reference parameters. For explicit self-removals during a scope transition, both ends are evaluated in
	 * the original scope and the surviving counterpart is resolved from the in-flight references.
	 *
	 * @param <T>                     type carrying reference values
	 * @param entityPrimaryKey       the primary key of the entity, must not be null
	 * @param sourceEntityScope      the source scope of the entity, must not be null
	 * @param targetEntityScope      the target scope of the entity, must not be null
	 * @param catalogSchema          the catalog schema, must not be null
	 * @param entitySchema           the entity schema, must not be null
	 * @param referenceName          the name of the reference, must not be null
	 * @param referenceBlockSupplier supplier for primary keys, must not be null
	 * @param mutationCollector      collector for mutations, must not be null
	 * @param createMode             the mode of this propagate function - it can either
	 *                               insert missing references or remove all existing
	 * @param implicitMutations      A set of implicit mutation behaviors to be used for
	 *                               generated external entity mutation.
	 */
	private <T> void propagateReferenceModification(
		int entityPrimaryKey,
		@Nonnull Scope sourceEntityScope,
		@Nonnull Scope targetEntityScope,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull String referenceName,
		@Nonnull Supplier<ReferenceBlock<T>> referenceBlockSupplier,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull CreateMode createMode,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations
	) {
		final ReferenceSchema referenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
		final String referencedEntityType = referenceSchema.getReferencedEntityType();
		// access the data store reader of referenced collection
		final DataStoreReader dataStoreReader = this.dataStoreReaderAccessor.apply(referencedEntityType);
		// and if such is found (collection might not yet exist, but we can still reference to it)
		if (dataStoreReader != null) {
			final Optional<ReferenceSchema> referencedSchemaRef = catalogSchema.getEntitySchema(referencedEntityType)
				.map(it -> ((EntitySchemaDecorator) it).getDelegate())
				.flatMap(
					it -> referenceSchema instanceof ReflectedReferenceSchema rrs ?
						of(it.getReferenceOrThrowException(rrs.getReflectedReferenceName())) :
						it.getReflectedReferenceFor(entitySchema.getName(), referenceName)
				);
			// if there is any reflected reference schemas
			if (referencedSchemaRef.isPresent()) {
				final ReferenceSchema referencedSchema = referencedSchemaRef.get();
				final String referencedSchemaName = referencedSchema.getName();
				final boolean allowsDuplicates = referencedSchema.getCardinality().allowsDuplicates();
				// lets collect all primary keys of the reference with the same name into a bitmap
				final ReferenceBlock<T> referenceBlock = referenceBlockSupplier.get();
				final PersistentRoaringBitmap referencedPrimaryKeys = referenceBlock.getReferencedPrimaryKeys();
				// the referenced (counterpart) entities may live in a different scope than this entity - the relation
				// may span both scopes (e.g. an archived holder referencing a live target); partition the referenced
				// primary keys by the scope the referenced entity currently exists in and evaluate the visibility
				// rule for each (entity scope, counterpart scope) pair separately
				final Scope[] scopes = Scope.values();
				final PersistentRoaringBitmap[] pksByScope = partitionReferencedPksByScope(dataStoreReader, referencedPrimaryKeys);
				final PersistentRoaringBitmap missingPks = pksByScope[scopes.length];

				// when the reflected reference is used, we can reuse shared reduced entity index
				final boolean hardReference = referenceName.equals(referencedSchemaName);
				switch (createMode) {
					case INSERT_MISSING -> {
						// a reflected reference may never point to a non-existent counterpart entity
						if (referenceSchema instanceof ReflectedReferenceSchema && !missingPks.isEmpty()) {
							throw new EntityMissingException(
								referencedEntityType, missingPks.toArray(),
								"Cannot set up main reference via reflected reference with name `" + referenceName + "`!"
							);
						}
						for (Scope counterpartScope : scopes) {
							final PersistentRoaringBitmap pksInScope = pksByScope[counterpartScope.ordinal()];
							// the counterpart reference is created only when the relation is maintained in the scope span
							if (pksInScope != null && isRelationMaintained(referenceSchema, referencedSchema, targetEntityScope, counterpartScope)) {
								generateMissing(
									entityPrimaryKey,
									mutationCollector,
									dataStoreReader,
									pksInScope,
									referenceSchema,
									referencedSchemaName,
									referencedEntityType,
									// only the keys of the partitions are read
									epk -> ReferencePartitions.resolveOfTargetForOwnerRead(
										this.dataStoreReader,
										targetEntityScope,
										referenceName,
										allowsDuplicates,
										epk
									),
									referenceBlock.getAttributeSupplier(),
									// we need to negate the predicate, because we want to insert missing references
									createCounterpartPresencePredicate(
										hardReference, dataStoreReader, referencedSchemaName, entityPrimaryKey,
										counterpartScope
									).negate(),
									// we need to take into account references removed in this turn
									getReferenceKeyManager()::isRepresentativeReferenceKeyRemoved,
									implicitMutations
								);
							}
						}
					}
					case REMOVE_NON_INDEXED -> {
						if (referenceSchema instanceof ReflectedReferenceSchema) {
							// this entity owns the reflected (mirror) side - when the visibility rule is broken the
							// mirror is discarded locally; a scope transition must never remove the primary reference
							// on the counterpart entity (the primary reference stays the source of truth the mirror
							// can be recreated from when visibility is regained)
							for (Scope counterpartScope : scopes) {
								final PersistentRoaringBitmap pksInScope = pksByScope[counterpartScope.ordinal()];
								if (pksInScope != null && !isRelationMaintained(referenceSchema, referencedSchema, targetEntityScope, counterpartScope)) {
									discardLocalReflectedReferences(referenceName, pksInScope, mutationCollector);
								}
							}
							// mirrors pointing to counterpart entities that no longer exist are discarded as well
							if (!missingPks.isEmpty()) {
								discardLocalReflectedReferences(referenceName, missingPks, mutationCollector);
							}
						} else {
							// the primary row survives scope loss; its mirror on a different entity may not
							for (final Scope counterpartScope : scopes) {
								final PersistentRoaringBitmap pksInScope = pksByScope[counterpartScope.ordinal()];
								if (pksInScope != null &&
									!isRelationMaintained(
										referenceSchema, referencedSchema, targetEntityScope, counterpartScope
									)) {
									if (this.changingExistingEntityScope) {
										final boolean sameCollection = this.entityType.equals(referencedEntityType);
										removeCounterparts(
											entityPrimaryKey, mutationCollector, pksInScope,
											referenceName, referencedSchemaName, referencedEntityType,
											Droppable::exists,
											(reference, counterpartKey) -> {
												final int epk = reference.getReferencedPrimaryKey();
												// the reflected-side branch handles mirrors on this entity
												return !(sameCollection && epk == entityPrimaryKey) &&
													containsExactReference(
														getReferencesStoragePart(referencedEntityType, epk),
														counterpartKey
													);
											}
										);
									} else {
										removeExistingEntityPks(
											entityPrimaryKey, mutationCollector, pksInScope, referenceSchema,
											referencedSchemaName, referencedEntityType,
											createCounterpartPresencePredicate(
												hardReference, dataStoreReader, referencedSchemaName, entityPrimaryKey,
												counterpartScope
											),
											Droppable::exists
										);
									}
								}
							}
						}
					}
					case REMOVE_ALL_EXISTING -> {
						final boolean scopeMove = this.changingExistingEntityScope &&
							sourceEntityScope != targetEntityScope;
						final boolean movedSelf = scopeMove && this.entityType.equals(referencedEntityType) &&
							referencedPrimaryKeys.contains(entityPrimaryKey);
						if (movedSelf && isRelationMaintained(
							referenceSchema, referencedSchema, sourceEntityScope, sourceEntityScope
						)) {
							removeCounterparts(
								entityPrimaryKey, mutationCollector, PersistentRoaringBitmap.bitmapOf(entityPrimaryKey),
								referenceName, referencedSchemaName, referencedEntityType,
								this::isScopeRetiredRow,
								(reference, counterpartKey) -> {
									if (!containsExactReference(this.referencesStorageContainer, counterpartKey)) {
										return false;
									}
									if (referenceSchema instanceof ReflectedReferenceSchema) {
										verifySelfPrimaryRemoval(referencedSchema, counterpartKey);
									}
									return getReferenceKeyManager().registerPendingSelfRemoval(counterpartKey);
								}
							);
						}

						// Explicit removal (reference removed or entity deleted) is propagated to the counterpart only
						// when the relation is maintained - a discarded mirror has nothing to clean up on the other
						// side and a dangling reference to a removed counterpart must remain freely removable. Other
						// endpoints have the same scope as they did before the upsert.
						for (final Scope counterpartScope : scopes) {
							final PersistentRoaringBitmap pksInScope = pksByScope[counterpartScope.ordinal()];
							if (pksInScope != null && isRelationMaintained(
								referenceSchema, referencedSchema, sourceEntityScope, counterpartScope
							)) {
								if (scopeMove) {
									removeCounterparts(
										entityPrimaryKey, mutationCollector, pksInScope,
										referenceName, referencedSchemaName, referencedEntityType,
										this::isScopeRetiredRow,
										(reference, counterpartKey) -> {
											final int epk = reference.getReferencedPrimaryKey();
											return !(movedSelf && epk == entityPrimaryKey) && containsExactReference(
												getReferencesStoragePart(referencedEntityType, epk), counterpartKey
											) && getReferenceKeyManager().registerPendingCounterpartRemoval(
												referencedEntityType, epk, counterpartKey
											);
										}
									);
								} else if (allowsDuplicates && !this.entityRemovedEntirely) {
									// A dropped duplicate's counterpart keeps its internal key but may still carry the
									// representative values from before an edit in this upsert, so a lookup by the
									// dropped row's values (the branch below) could miss it or hit a sibling's
									// counterpart. Remove it by its exact key instead.
									removeCounterparts(
										entityPrimaryKey, mutationCollector, pksInScope,
										referenceName, referencedSchemaName, referencedEntityType, Droppable::dropped,
										(reference, counterpartKey) -> containsExactReference(
											getReferencesStoragePart(
												referencedEntityType, reference.getReferencedPrimaryKey()
											),
											counterpartKey
										)
									);
								} else {
									removeExistingEntityPks(
										entityPrimaryKey, mutationCollector, pksInScope, referenceSchema,
										referencedSchemaName, referencedEntityType,
										createCounterpartPresencePredicate(
											hardReference, dataStoreReader, referencedSchemaName, entityPrimaryKey,
											counterpartScope
										),
										Droppable::dropped
									);
								}
							}
						}
					}
				}
			}
		}
	}

	/**
	 * Refuses removal of a self primary through its mirror when a new primary already occupies the same partition.
	 * Removing that membership would also remove the replacement's membership for the same owner.
	 *
	 * @param primarySchema schema defining the primary partition's representative attributes
	 * @param retiredPrimary full key of the primary which the mirror removal would retire
	 * @throws InvalidMutationException when a new row shares the retired primary's representative key
	 */
	private void verifySelfPrimaryRemoval(
		@Nonnull ReferenceSchema primarySchema,
		@Nonnull ReferenceKey retiredPrimary
	) {
		if (!primarySchema.getCardinality().allowsDuplicates()) {
			return;
		}
		final RepresentativeAttributeDefinition definition = primarySchema.getRepresentativeAttributeDefinition();
		final ReferenceContract original =
			this.referencesStorageContainer.findReferenceOrThrowException(retiredPrimary);
		final Serializable[] values = definition.getRepresentativeValues(original);
		final ReferenceKey group = new ReferenceKey(retiredPrimary.referenceName(), retiredPrimary.primaryKey());
		final ReferenceKeyManager keyManager = getReferenceKeyManager();
		for (final ReferenceContract candidate :
			this.referencesStorageContainer.findAllReferences(group, Droppable::exists)) {
			final ReferenceKey key = candidate.getReferenceKey();
			if (key.internalPrimaryKey() != retiredPrimary.internalPrimaryKey() &&
				keyManager.isInsertedDuringScopeChange(key) &&
				Arrays.equals(values, definition.getRepresentativeValues(candidate))) {
				throw new InvalidMutationException(
					"Cannot change scope, remove a self-reference mirror, and insert a primary with the same " +
						"representative attributes in one upsert. Remove the mirror before inserting the primary."
				);
			}
		}
	}

	/**
	 * Verifies the presence and correctness of reference attributes based on the provided schemas
	 * and ensures all mandatory attributes are accounted for. It checks for missing attributes,
	 * processes attributes with default values, and updates the mutation collector if necessary.
	 * Attribute propagation runs after this check so a removed key carries any replacement value selected here.
	 *
	 * On an existing entity the verification covers the references the batch touched, not the whole container:
	 * an untouched reference is trusted to have been compliant when it was last written. A schema change that
	 * makes an already-stored reference non-compliant — a reference attribute newly made mandatory, or newly
	 * given a default value — is therefore not detected by a later upsert that touches a *different* reference
	 * of the same entity, where it once would have been repaired (or refused) by that unrelated write. Such an
	 * entity is repaired by writing the reference itself. That narrowing is deliberate.
	 * Three conditions still send the check back over the whole container: an entity-scoped locale added by the
	 * batch ({@link #hasAddedEntityLocale()}), decided here, plus the two unresolvable-key conditions listed on
	 * {@link #collectTouchedReferences}.
	 *
	 * @param scope The scope of the current operation.
	 * @param entityStorageContainer The container representing the entity's body storage.
	 * @param referencesStoragePart The container holding the entity's references storage, which may be null.
	 * @param inputMutations A list of mutations providing input for the verification.
	 * @param missingMandatedAttributes A list to collect information about missing mandated attributes.
	 * @param mutationCollector The collector for recording attribute mutations.
	 * @param implicitMutations The set of implicit mutation behaviors to consider during the verification process.
	 * @param scanAllReferences True for a brand-new entity, whose every reference must be verified. False for an
	 *                          existing one, where only the references the mutations touched are re-verified - see
	 *                          {@link #collectTouchedReferences} for why, and for the two unresolvable-key
	 *                          conditions that send this path back to the full scan anyway. An added entity-scoped
	 *                          locale ({@link #hasAddedEntityLocale()}) is a third such condition, and this method
	 *                          decides it rather than that one.
	 */
	private void verifyReferenceAttributes(
		@Nonnull Scope scope,
		@Nonnull EntityBodyStoragePart entityStorageContainer,
		@Nullable ReferencesStoragePart referencesStoragePart,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull List<Object> missingMandatedAttributes,
		@Nonnull MutationCollector mutationCollector,
		@Nonnull EnumSet<ImplicitMutationBehavior> implicitMutations,
		boolean scanAllReferences
	) throws MandatoryAttributesNotProvidedException {
		if (referencesStoragePart == null) {
			return;
		}

		final CatalogSchema catalogSchema = this.catalogSchemaAccessor.get();
		final EntitySchema entitySchema = this.schemaAccessor.get();

		final boolean propagateAttributes = implicitMutations.contains(
			ImplicitMutationBehavior.GENERATE_REFLECTED_REFERENCES
		);
		final Map<ReferenceKeyWithAttributeKey, AttributeMutation> resolvedRemovals = propagateAttributes ?
			collectReferenceAttributeRemovals(referencesStoragePart, inputMutations) : Collections.emptyMap();

		final Set<Locale> entityLocales = entityStorageContainer.getLocales();
		final List<AttributeKey> missingReferenceMandatedAttribute = new LinkedList<>();
		// the only per-reference state the handler needs is the reference key; carrying it through a single-element
		// holder lets the handler (and its captured context) be allocated once per call instead of once per reference
		final ReferenceKey[] currentReferenceKey = new ReferenceKey[1];
		final MissingAttributeHandler missingAttributeHandler = (defaultValue, nullable, attributeKey) -> {
			Assert.isPremiseValid(attributeKey != null, "Attribute key must not be null!");
			if (defaultValue == null) {
				if (!nullable) {
					missingReferenceMandatedAttribute.add(attributeKey);
				}
			} else {
				final UpsertAttributeMutation defaultMutation = new UpsertAttributeMutation(attributeKey, defaultValue);
				mutationCollector.addLocalMutation(
					new ReferenceAttributeMutation(currentReferenceKey[0], defaultMutation)
				);
				if (!resolvedRemovals.isEmpty()) {
					resolvedRemovals.replace(
						new ReferenceKeyWithAttributeKey(currentReferenceKey[0], attributeKey), defaultMutation
					);
				}
			}
		};
		// An existing entity only needs the references the mutations actually touched re-verified - EXCEPT when the
		// batch added an entity locale. `processReferenceAttributesWithDefaultValue` iterates the entity locales for
		// every localized mandatory / default-valued attribute, so a new entity locale makes references the batch
		// never touched non-compliant in that locale. Falling back to the full scan there is deliberate: the partial
		// alternative (re-scanning everything against only the added locales) would have to exclude the references
		// verified by the touched pass, and the two key forms cannot be compared reliably enough to make that
		// exclusion safe. Adding an entity locale is rare, and the full scan is what used to happen unconditionally.
		final List<Reference> touchedReferences = scanAllReferences || hasAddedEntityLocale() ?
			null : collectTouchedReferences(referencesStoragePart, inputMutations);

		if (touchedReferences == null) {
			ReferenceSchema referenceSchema = null;
			for (Reference reference : referencesStoragePart.getReferences()) {
				if (reference.exists()) {
					if (referenceSchema == null ||
						!referenceSchema.getName().equals(reference.getReferenceName())) {
						referenceSchema = entitySchema.getReferenceOrThrowException(reference.getReferenceName());
					}
					verifySingleReferenceAttributes(
						referenceSchema, entityLocales, reference, currentReferenceKey,
						missingReferenceMandatedAttribute, missingMandatedAttributes, missingAttributeHandler
					);
				}
			}
		} else {
			for (final Reference reference : touchedReferences) {
				verifySingleReferenceAttributes(
					entitySchema.getReferenceOrThrowException(reference.getReferenceName()),
					entityLocales, reference, currentReferenceKey,
					missingReferenceMandatedAttribute, missingMandatedAttributes, missingAttributeHandler
				);
			}
		}
		if (propagateAttributes) {
			propagateOrphanedReferenceAttributeMutations(
				scope, catalogSchema, entitySchema, referencesStoragePart, inputMutations, resolvedRemovals,
				mutationCollector
			);
		}
	}

	/**
	 * Verifies a surviving reference against the mandatory and default-valued attributes its schema declares,
	 * records any that are missing and emits default-value mutations for the rest. A replacement mirror whose check is
	 * deferred - it is about to be discarded, or it receives its values from an explicit self primary in a generated
	 * batch - is skipped.
	 *
	 * Extracted so the full scan and the touched-references-only scan share one implementation - the two paths must
	 * never diverge in what they consider compliant.
	 *
	 * @param referenceSchema                  schema of the verified reference
	 * @param entityLocales                    locales the entity declares, probed for localized attributes
	 * @param reference                        the reference being verified
	 * @param currentReferenceKey              single-element holder pointing the shared handler at this reference
	 * @param missingReferenceMandatedAttribute scratch list the handler accumulates missing attributes into
	 * @param missingMandatedAttributes        output list of missing mandatory attributes across all references
	 * @param missingAttributeHandler          handler invoked for each missing / defaulted attribute
	 */
	private void verifySingleReferenceAttributes(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull Set<Locale> entityLocales,
		@Nonnull Reference reference,
		@Nonnull ReferenceKey[] currentReferenceKey,
		@Nonnull List<AttributeKey> missingReferenceMandatedAttribute,
		@Nonnull List<Object> missingMandatedAttributes,
		@Nonnull MissingAttributeHandler missingAttributeHandler
	) {
		// skip references whose schema declares no mandatory / default-valued attributes -
		// there is nothing to verify or default here, so we avoid probing the reference attributes
		// for the common case
		if (referenceSchema.getNonNullableOrDefaultValueAttributes().isEmpty() ||
			(this.changingExistingEntityScope &&
				getReferenceKeyManager().isMirrorAttributeCheckDeferred(reference.getReferenceKey()))) {
			return;
		}
		missingReferenceMandatedAttribute.clear();
		// point the shared handler at the reference currently being verified
		currentReferenceKey[0] = reference.getReferenceKey();

		// probe the reference directly for each mandatory / default-valued schema attribute instead of
		// materializing the full key set of the reference (a HashSet per reference on the hot path)
		processReferenceAttributesWithDefaultValue(
			referenceSchema, entityLocales, reference, missingAttributeHandler
		);

		if (!missingReferenceMandatedAttribute.isEmpty()) {
			missingMandatedAttributes.add(
				new MissingReferenceAttribute(
					referenceSchema.getName(),
					new ArrayList<>(missingReferenceMandatedAttribute)
				)
			);
		}
	}

	/**
	 * Picks the references of an existing entity whose attributes {@link #verifyReferenceAttributes} checks: the
	 * reference container when the batch dirtied it, the stored container when the batch added an entity locale, and
	 * none otherwise.
	 *
	 * The choice is not gated on the dirty flag alone, because an added entity locale makes references non-compliant
	 * without touching any of them: `processReferenceAttributesWithDefaultValue` iterates the ENTITY locales for every
	 * localized mandatory / default-valued attribute. A batch that only writes a localized attribute or
	 * associated-data value in a locale the entity did not yet declare therefore leaves every existing reference short
	 * of that locale's value, and the reference container never becomes dirty to say so - it is usually not even
	 * loaded.
	 *
	 * Gating on the dirty flag alone made the outcome depend on an unrelated co-mutation: the same locale introduced
	 * alongside any reference write repaired EVERY reference, and introduced on its own repaired none. Loading the
	 * container for the locale-added case costs one storage read on a batch that adds an entity locale, which is rare;
	 * a clean container is never persisted (`addIfDirty`) and never sorted again (`assignMissingIdsAndSort`
	 * short-circuits once primary keys are assigned).
	 *
	 * @param referencesDirty whether the reference container is dirty, read by the caller at the moment its branch
	 *                        requires
	 * @return the references to verify, or `null` when there is nothing to verify
	 */
	@Nullable
	private ReferencesStoragePart selectReferencesToVerify(boolean referencesDirty) {
		if (referencesDirty) {
			return this.referencesStorageContainer;
		} else if (hasAddedEntityLocale()) {
			return getReferencesStoragePart(this.entityType, this.entityPrimaryKey);
		} else {
			return null;
		}
	}

	/**
	 * Tells whether this entity application added an entity-scoped locale.
	 *
	 * Only {@link LocaleScope#ENTITY} counts: it is registered solely when the entity's own locale set actually
	 * changed, so an attribute written in a locale the entity already declares does not trigger it.
	 *
	 * Answers two questions for an existing entity, with or without a scope change, and they are easy to confuse. It
	 * decides **whether** the entity's references are verified at all when the reference container is clean - a
	 * locale-only batch would otherwise be skipped entirely ({@link #selectReferencesToVerify}) - and, once
	 * verification runs, **how much** of the container it covers, by sending {@link #verifyReferenceAttributes} back
	 * to the full scan.
	 *
	 * @return true when at least one added locale carries {@link LocaleScope#ENTITY}
	 */
	private boolean hasAddedEntityLocale() {
		if (this.addedLocales == null) {
			return false;
		}
		for (final EnumSet<LocaleScope> scopes : this.addedLocales.values()) {
			if (scopes.contains(LocaleScope.ENTITY)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Resolves the references named by the incoming mutations, so an existing entity can be verified without walking
	 * its whole reference container.
	 *
	 * This is the point of the optimization: a nested application on an *entangled* entity - one reached through a
	 * reflected reference - carries a handful of mutations while the entity itself may hold thousands of references
	 * accumulated from every entity that points at it. Scanning all of them per application made bulk ingest cost
	 * grow with catalog size (issue #1531).
	 *
	 * Resolution is by binary search over the (name, primary key)-ordered container. **Returns `null` whenever any
	 * key cannot be resolved unambiguously**, which makes the caller fall back to the full scan - the incremental
	 * path must never verify less than the full one would. Exactly two conditions make THIS method return `null`:
	 *
	 * - the key carries no known internal primary key, so it names no single reference to look up;
	 * - the container holds no slot for the key at all, which means the key is stale rather than that there is
	 *   nothing to verify.
	 *
	 * They are not the whole fall-back set. {@link #verifyReferenceAttributes} adds a third condition of its own
	 * and evaluates it BEFORE calling this method at all - an entity-scoped locale added by the batch
	 * ({@link #hasAddedEntityLocale()}) - so an audit of what still reaches the full scan has to read both sites.
	 *
	 * A reference the batch **removed** is none of the three: its slot resolves, so the key is proved current, and
	 * it is skipped exactly as the full scan skips it on its own `exists()` check. A batch containing a removal
	 * therefore stays on the incremental path.
	 *
	 * @param referencesStoragePart the container to resolve against
	 * @param inputMutations        mutations applied to this entity in this batch
	 * @return the touched, still-existing references, or null when the caller must scan everything
	 */
	@Nullable
	private List<Reference> collectTouchedReferences(
		@Nonnull ReferencesStoragePart referencesStoragePart,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations
	) {
		List<Reference> result = null;
		Set<ReferenceKey> seen = null;
		for (final LocalMutation<?, ?> inputMutation : inputMutations) {
			if (!(inputMutation instanceof final ReferenceMutation<?> referenceMutation)) {
				continue;
			}
			final ReferenceKey referenceKey =
				getReferenceKeyManager().getAssignedReferenceKey(referenceMutation.getReferenceKey());
			// only a key resolved to a concrete reference can be looked up without ambiguity; anything else
			// (an unassigned or generic key) sends the caller back to the full scan
			if (!referenceKey.isKnownInternalPrimaryKey()) {
				return null;
			}
			if (seen == null) {
				seen = CollectionUtils.createHashSet(inputMutations.size());
				result = new ArrayList<>(inputMutations.size());
			}
			if (!seen.add(referenceKey)) {
				continue;
			}
			// resolved including a dropped reference on purpose: the two cases below are different verdicts, and
			// `findReference` cannot tell them apart
			final Reference resolvedReference = referencesStoragePart.findReferenceIncludingDropped(referenceKey);
			// A mutation naming a reference the container holds no slot for at all means our key is stale, not
			// that there is nothing to verify: `ReferenceKeyManager#reassignReferenceKey` only mirrors a
			// reassignment into `assignedPrimaryKeys` when the old key is present in `createdReferenceKeys`, so a
			// reference whose already-positive internal id is reassigned outside that path leaves us holding the
			// pre-reassignment key. Falling back to the full scan is the only safe reading - silently verifying
			// fewer references than before would surface as a missing default value, with no exception anywhere.
			if (resolvedReference == null) {
				return null;
			}
			// A reference the batch dropped is skipped rather than verified, exactly as the full scan skips it on
			// its own `exists()` check - and unlike the stale key above, the slot proves the key resolved, so the
			// batch stays on the incremental path instead of paying the whole-container scan for every removal.
			if (resolvedReference.exists()) {
				result.add(resolvedReference);
			}
		}
		return result == null ? List.of() : result;
	}

	/**
	 * Collects the final explicit state of keys with a removal in the input batch. Owner-side default verification
	 * replaces an entry when it schedules a default for that exact key.
	 *
	 * @param references owner references after the explicit batch
	 * @param inputMutations mutations applied to the owner
	 * @return the removal or final explicit upsert for each removed reference attribute key
	 */
	@Nonnull
	private Map<ReferenceKeyWithAttributeKey, AttributeMutation> collectReferenceAttributeRemovals(
		@Nonnull ReferencesStoragePart references,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations
	) {
		final Map<ReferenceKeyWithAttributeKey, AttributeMutation> removals = new LazyHashMap<>(inputMutations.size());
		for (final LocalMutation<?, ?> inputMutation : inputMutations) {
			if (inputMutation instanceof ReferenceAttributeMutation ram &&
				ram.getAttributeMutation() instanceof RemoveAttributeMutation removal) {
				final ReferenceKey assignedKey =
					getReferenceKeyManager().getAssignedReferenceKey(ram.getReferenceKey());
				final Reference reference = findMutatedReference(references, assignedKey);
				final AttributeKey attributeKey = ram.getAttributeKey();
				final AttributeValue value = reference != null && reference.exists() &&
					reference.isAttributeValuePresentAndExists(attributeKey) ?
					((ReferenceContract) reference).getAttributeValue(attributeKey).orElseThrow() : null;
				removals.put(
					new ReferenceKeyWithAttributeKey(
						reference == null ? assignedKey : reference.getReferenceKey(), attributeKey
					),
					value == null ? removal : new UpsertAttributeMutation(attributeKey, value.value())
				);
			}
		}
		return removals;
	}

	/**
	 * Finds the reference row a reference attribute mutation of the batch addresses, so that the removal collection
	 * and the propagation key the same row. A generic key resolves to the single live row of its reference: a batch
	 * that removes the reference and inserts it again under a new key leaves a dropped and a live row with the same
	 * name and primary key, and a positional lookup refuses a generic key matching both as ambiguous.
	 *
	 * @param references   owner references after the explicit batch
	 * @param referenceKey assigned key of the mutated reference
	 * @return the addressed row, dropped or not, or `null` when there is none - for a generic key also when more than
	 *         one live row matches it
	 */
	@Nullable
	private static Reference findMutatedReference(
		@Nonnull ReferencesStoragePart references,
		@Nonnull ReferenceKey referenceKey
	) {
		if (referenceKey.isUnknownReference()) {
			final List<ReferenceContract> liveReferences =
				references.findAllReferences(referenceKey, ReferenceContract::exists);
			return liveReferences.size() == 1 ? (Reference) liveReferences.get(0) : null;
		} else {
			return references.findReferenceIncludingDropped(referenceKey);
		}
	}

	/**
	 * Replays reference attribute edits on surviving counterparts. If the batch removed an attribute, propagates
	 * the owner's resolved value or absence once for that key. Edits of a reference the batch removed are not
	 * replayed where that removal already retires the counterpart.
	 *
	 * @param scope             The scope of the entity after the batch; differing from its initial scope means the
	 *                          batch moved it.
	 * @param catalogSchema     The schema of the catalog, containing metadata about the entire data catalog.
	 * @param entitySchema      The schema of the entity, containing metadata about the specific entity type.
	 * @param references        The owner's references after the explicit batch.
	 * @param inputMutations    The local mutations applied to the owner.
	 * @param resolvedRemovals  The final owner mutation of each reference attribute key the batch removed. The
	 *                          method consumes it: the first edit of such a key propagates the final mutation and
	 *                          nulls the entry, later edits of the key are skipped.
	 * @param mutationCollector The collector used to gather and store mutations that need to be externally applied.
	 */
	private void propagateOrphanedReferenceAttributeMutations(
		@Nonnull Scope scope,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferencesStoragePart references,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull Map<ReferenceKeyWithAttributeKey, AttributeMutation> resolvedRemovals,
		@Nonnull MutationCollector mutationCollector
	) {
		// go through all input mutations
		final Map<EntityReference, List<ReferenceAttributeMutation>>
			referenceAttributeMutationsByEntityReference = new LazyHashMap<>(inputMutations.size());
		// attribute mutations of one reference arrive in a run, so the schema resolved for the previous mutation is
		// almost always the one needed again - a name comparison is cheaper than a repeated map lookup
		ReferenceSchema lastResolvedReferenceSchema = null;
		for (LocalMutation<?, ?> inputMutation : inputMutations) {
			// and check if there are any reference attribute mutation
			if (inputMutation instanceof ReferenceAttributeMutation ram) {
				final ReferenceKey referenceKey = getReferenceKeyManager().getAssignedReferenceKey(ram.getReferenceKey());
				// A removal in the same batch already retires the counterpart of a removed reference. That covers every
				// removed reference when the entity ends the batch in another scope; otherwise only a known row that
				// ends the batch dropped, as a removed key may also name a row re-inserted as live.
				final boolean retiredByBatchRemoval =
					!getReferenceKeyManager().isReferenceKeyNotRemoved(referenceKey) &&
						((this.changingExistingEntityScope && this.initialEntityScope != scope) ||
							(referenceKey.isKnownInternalPrimaryKey() &&
								references.findReference(referenceKey).isEmpty()));
				if (retiredByBatchRemoval) {
					continue;
				}
				AttributeMutation attributeMutation = ram.getAttributeMutation();
				if (!resolvedRemovals.isEmpty()) {
					final Reference reference = referenceKey.isKnownInternalPrimaryKey() ?
						null : findMutatedReference(references, referenceKey);
					final ReferenceKeyWithAttributeKey key = new ReferenceKeyWithAttributeKey(
						reference == null ? referenceKey : reference.getReferenceKey(), ram.getAttributeKey()
					);
					if (resolvedRemovals.containsKey(key)) {
						// the first edit of a removed key emits its final state and nulls the entry; later edits of
						// that key are skipped
						attributeMutation = resolvedRemovals.put(key, null);
						if (attributeMutation == null) {
							continue;
						}
					}
				}
				// find the reference schema
				final String referenceName = referenceKey.referenceName();
				if (lastResolvedReferenceSchema == null ||
					!lastResolvedReferenceSchema.getName().equals(referenceName)) {
					lastResolvedReferenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
				}
				final ReferenceSchema referenceSchema = lastResolvedReferenceSchema;
				// Creation propagation already copies the attributes of inserted references and recreated counterparts.
				if (!getReferenceKeyManager().isReferenceMarkedForCreationPropagation(referenceKey)) {
					// access the data store reader of referenced collection
					final DataStoreReader dataStoreReader =
						this.dataStoreReaderAccessor.apply(referenceSchema.getReferencedEntityType());
					// and if such is found (collection might not yet exist, but we can still reference to it)
					if (dataStoreReader != null) {
						// the referenced entity may live in a different scope than this entity - locate it first
						final Scope counterpartScope = findScopeOfReferencedEntity(dataStoreReader, referenceKey.primaryKey());
						if (counterpartScope != null) {
							// if the current reference is a reflected reference
							if (referenceSchema instanceof ReflectedReferenceSchema rrsc) {
								final Optional<ReferenceSchemaContract> counterpartSchema = catalogSchema
									.getEntitySchema(rrsc.getReferencedEntityType())
									.flatMap(it -> it.getReference(rrsc.getReflectedReferenceName()));
								final boolean attributeSharedWithCounterpart = counterpartSchema.isPresent() &&
									rrsc.getInheritedAttributes().contains(ram.getAttributeKey().attributeName());
								// create a mutation to counterpart reference in the referenced entity, but only if
								// the attribute is inherited - a same-named local declaration is independent of the
								// original - and the relation is maintained for the current scope span (an
								// invisible mirror would not exist to update)
								if (attributeSharedWithCounterpart &&
									isRelationMaintained(referenceSchema, counterpartSchema.get(), scope, counterpartScope)) {
									final ReferenceKey referenceKeyToUpdate = new ReferenceKey(
										rrsc.getReflectedReferenceName(), this.entityPrimaryKey,
										ram.getReferenceKey().internalPrimaryKey()
									);
									if (getReferenceKeyManager().isReferenceKeyNotRemoved(referenceKeyToUpdate)) {
										// only if the counterpart reference wasn't removed in the same update
										registerPropagatedReferenceAttributeMutation(
											referenceSchema, attributeMutation,
											referenceAttributeMutationsByEntityReference,
											referenceKey, referenceKeyToUpdate
										);
									}
								}
							} else {
								// otherwise check whether there is reflected reference in the referenced entity
								// that relates to our standard reference
								final Optional<ReflectedReferenceSchema> reflectedReferenceSchema =
									catalogSchema.getEntitySchema(referenceSchema.getReferencedEntityType())
									             .map(it -> ((EntitySchemaDecorator) it).getDelegate())
									             .flatMap(it -> it.getReflectedReferenceFor(
										                      entitySchema.getName(),
										                      referenceName
									                      )
									             );
								if (reflectedReferenceSchema.isPresent()) {
									final ReflectedReferenceSchema rrsc = reflectedReferenceSchema.get();
									// if such is found, create a mutation to counterpart reflected reference
									// in the referenced entity
									final boolean attributeSharedWithCounterpart = rrsc.getInheritedAttributes()
										.contains(ram.getAttributeKey().attributeName());
									// create a mutation to counterpart reference in the referenced entity, but only
									// if the reflection inherits the attribute - a same-named local declaration
									// there is independent - and the relation is maintained for the current scope
									// span (a discarded mirror cannot be updated)
									if (attributeSharedWithCounterpart &&
										isRelationMaintained(referenceSchema, rrsc, scope, counterpartScope)) {
										final ReferenceKey referenceKeyToUpdate = new ReferenceKey(
											rrsc.getName(), this.entityPrimaryKey,
											ram.getReferenceKey().internalPrimaryKey()
										);
										if (getReferenceKeyManager().isReferenceKeyNotRemoved(referenceKeyToUpdate)) {
											// only if the counterpart reference wasn't removed in the same update
											registerPropagatedReferenceAttributeMutation(
												referenceSchema, attributeMutation,
												referenceAttributeMutationsByEntityReference,
												referenceKey, referenceKeyToUpdate
											);
										}
									}
								}
							}
						}
					}
				}
			}
		}
		// finally register upsert mutations for all collected reference attribute mutations
		for (Entry<EntityReference, List<ReferenceAttributeMutation>> entry :
			referenceAttributeMutationsByEntityReference.entrySet()) {
			mutationCollector.addExternalMutation(
				new ServerEntityUpsertMutation(
					entry.getKey().getType(),
					entry.getKey().primaryKey(),
					EntityExistence.MUST_EXIST,
					EnumSet.noneOf(ImplicitMutationBehavior.class),
					true,
					true,
					entry.getValue().toArray(ReferenceAttributeMutation[]::new)
				)
			);
		}
	}

	/**
	 * Registers a propagated reference attribute mutation by associating it with a specific entity reference
	 * and grouping it within a map of reference attribute mutations by entity reference.
	 *
	 * @param referenceSchema The schema of the reference that defines the metadata and constraints for the reference.
	 * @param attributeMutation The attribute mutation to propagate to the counterpart reference.
	 * @param referenceAttributeMutationsByEntityReference A map that organizes reference attribute mutations
	 *        by the corresponding entity reference.
	 * @param referenceKey The key of the reference for which the mutation is being registered.
	 * @param referenceKeyToUpdate The key of the counterpart reference that receives the mutation.
	 */
	private static void registerPropagatedReferenceAttributeMutation(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull AttributeMutation attributeMutation,
		@Nonnull Map<EntityReference, List<ReferenceAttributeMutation>> referenceAttributeMutationsByEntityReference,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceKey referenceKeyToUpdate
	) {
		referenceAttributeMutationsByEntityReference.computeIfAbsent(
			new EntityReference(
				referenceSchema.getReferencedEntityType(),
				referenceKey.primaryKey()
			),
			// we don't expect many mutations per entity reference
			it -> new LinkedList<>()
		).add(
			new ReferenceAttributeMutation(
				referenceKeyToUpdate,
				toInvertedTypeAttributeMutation(attributeMutation)
			)
		);
	}

	/**
	 * Verifies that all mandatory (non-nullable) associated data are present on the entity.
	 *
	 * @param entityStorageContainer the entity body storage part to validate
	 * @throws MandatoryAssociatedDataNotProvidedException if any mandatory associated data is missing
	 *                                                     or if the entity has no locales but non-nullable
	 *                                                     localized associated data are defined in the schema
	 */
	private void verifyMandatoryAssociatedData(
		@Nonnull EntityBodyStoragePart entityStorageContainer
	) throws MandatoryAssociatedDataNotProvidedException {
		final EntitySchema entitySchema = this.schemaAccessor.get();
		final Collection<AssociatedDataSchema> nonNullableAssociatedData = entitySchema.getNonNullableAssociatedData();
		if (nonNullableAssociatedData.isEmpty()) {
			return;
		}

		final Set<AssociatedDataKey> availableAssociatedDataKeys = this.entityContainer.getAssociatedDataKeys();
		final Set<Locale> entityLocales = entityStorageContainer.getLocales();

		List<AssociatedDataKey> missingMandatedAssociatedData = null;
		for (final AssociatedDataSchema associatedData : nonNullableAssociatedData) {
			if (associatedData.isLocalized()) {
				for (final Locale locale : entityLocales) {
					final AssociatedDataKey key = new AssociatedDataKey(associatedData.getName(), locale);
					if (!availableAssociatedDataKeys.contains(key)) {
						if (missingMandatedAssociatedData == null) {
							missingMandatedAssociatedData = new LinkedList<>();
						}
						missingMandatedAssociatedData.add(key);
					}
				}
			} else {
				final AssociatedDataKey key = new AssociatedDataKey(associatedData.getName());
				if (!availableAssociatedDataKeys.contains(key)) {
					if (missingMandatedAssociatedData == null) {
						missingMandatedAssociatedData = new LinkedList<>();
					}
					missingMandatedAssociatedData.add(key);
				}
			}
		}

		if (missingMandatedAssociatedData != null && !missingMandatedAssociatedData.isEmpty()) {
			throw new MandatoryAssociatedDataNotProvidedException(entitySchema.getName(), missingMandatedAssociatedData);
		}

		// verify that entity has at least one locale if non-nullable localized associated data exist
		if (entityLocales.isEmpty()) {
			final List<String> nonNullableLocalizedAssociatedData = nonNullableAssociatedData
				.stream()
				.filter(AssociatedDataSchema::isLocalized)
				.map(AssociatedDataSchema::getName)
				.sorted()
				.toList();
			if (!nonNullableLocalizedAssociatedData.isEmpty()) {
				throw new MandatoryAssociatedDataNotProvidedException(
					"Entity `" + entitySchema.getName() + "` requires at least one locale because it has " +
						"non-nullable localized associated data: " +
						nonNullableLocalizedAssociatedData.stream()
							.map(it -> "`" + it + "`")
							.collect(Collectors.joining(", ")) + "."
				);
			}
		}
	}

	/**
	 * Verifies the removal of mandatory associated data and ensures that all required associated data
	 * are provided. If any mandatory associated data is removed and left unpopulated, this method
	 * throws a {@link MandatoryAssociatedDataNotProvidedException}.
	 *
	 * This method processes only the associated data marked as "dirty" and "empty", identifying the
	 * ones that are mandatory according to the provided entity schema. The verification involves:
	 * - Collecting the mandatory associated data names from the entity schema.
	 * - Filtering out the associated data that is dirty, empty, and mandatory.
	 * - Skipping localized associated data whose locale has been dropped from the entity (removing
	 *   all localized data for a locale is allowed as long as at least one locale remains).
	 * - Checking if there are any missing mandatory associated data.
	 *
	 * If any mandatory associated data is missing, the method raises an exception containing the details
	 * of the missing data and the entity type to ensure that all necessary data is provided before proceeding.
	 *
	 * @throws MandatoryAssociatedDataNotProvidedException if any mandatory associated data is missing
	 *                                                     or if the entity has no locales but non-nullable
	 *                                                     localized associated data are defined in the schema
	 */
	private void verifyRemovedMandatoryAssociatedData() {
		final Set<Locale> entityLocales = this.entityContainer.getLocales();
		List<AssociatedDataKey> missingMandatedAssociatedData = null;
		Set<String> mandatoryAssociatedData = null;
		if (this.associatedDataContainers != null) {
			for (final AssociatedDataStoragePart part : this.associatedDataContainers.values()) {
				// only dirty containers that have been emptied are candidates for a missing mandatory value
				if (!part.isDirty() || !part.isEmpty()) {
					continue;
				}
				// lazily resolve the set of mandatory associated data names on the first candidate
				if (mandatoryAssociatedData == null) {
					final Collection<AssociatedDataSchema> nonNullableAssociatedData =
						this.schemaAccessor.get().getNonNullableAssociatedData();
					mandatoryAssociatedData = CollectionUtils.createHashSet(nonNullableAssociatedData.size());
					for (final AssociatedDataSchema associatedData : nonNullableAssociatedData) {
						mandatoryAssociatedData.add(associatedData.getName());
					}
				}
				final AssociatedDataValue value = part.getValue();
				if (value == null || !mandatoryAssociatedData.contains(value.key().associatedDataName())) {
					continue;
				}
				final AssociatedDataKey key = value.key();
				// skip localized associated data whose locale has been dropped from the entity
				if (key.locale() != null && !entityLocales.contains(key.locale())) {
					continue;
				}
				if (missingMandatedAssociatedData == null) {
					missingMandatedAssociatedData = new LinkedList<>();
				}
				missingMandatedAssociatedData.add(key);
			}
		}

		if (missingMandatedAssociatedData != null && !missingMandatedAssociatedData.isEmpty()) {
			throw new MandatoryAssociatedDataNotProvidedException(this.entityType, missingMandatedAssociatedData);
		}

		// verify that entity retains at least one locale if non-nullable localized associated data exist
		if (entityLocales.isEmpty()) {
			final EntitySchema entitySchema = this.schemaAccessor.get();
			final List<String> nonNullableLocalizedAssociatedData = entitySchema.getNonNullableAssociatedData()
				.stream()
				.filter(AssociatedDataSchema::isLocalized)
				.map(AssociatedDataSchema::getName)
				.sorted()
				.toList();
			if (!nonNullableLocalizedAssociatedData.isEmpty()) {
				throw new MandatoryAssociatedDataNotProvidedException(
					"Entity `" + this.entityType + "` requires at least one locale because it has " +
						"non-nullable localized associated data: " +
						nonNullableLocalizedAssociatedData.stream()
							.map(it -> "`" + it + "`")
							.collect(Collectors.joining(", ")) + "."
				);
			}
		}
	}

	/**
	 * Verifies the cardinality constraints of references as defined in the entity schema.
	 * Ensures that each reference complies with its respective cardinality requirements. If any violations are found,
	 * a {@link ReferenceCardinalityViolatedException} is thrown with details of the violations.
	 *
	 * The verification is a single run-length scan of the reference array that allocates nothing unless a violation
	 * is actually found. A plain scan is sufficient because {@link ReferencesStoragePart#getReferences()} is always
	 * sorted by {@link ReferenceContract#FULL_COMPARATOR} - i.e. by reference name, then referenced primary key and
	 * finally by internal primary key. The invariant is asserted in
	 * {@link ReferencesStoragePart#assignMissingIdsAndSort()} and re-established by re-sorting the array after each
	 * modification of the container. It implies that:
	 *
	 * - references sharing the same name form a single contiguous run, so the number of references of a particular
	 *   name is a mere length of that run and needs no auxiliary map,
	 * - references sharing the same key are adjacent within such run, so duplicates are recognized by comparing the
	 *   examined key with the head of the currently examined cluster of equal keys.
	 *
	 * **Reference key equality invariant:** {@link ReferenceKey#equals(Object)} takes the internal primary key into
	 * account only when it is known (positive) on both compared sides, and is therefore not transitive for a mixture
	 * of keys with known and unknown internal primary keys. This method never observes such a mixture - it is called
	 * from {@link #verifyConsistency()}, which runs only after {@link #finishLocalMutationExecutionPhase()} assigned
	 * terminal (positive) internal primary keys to all the references of the container, so all the keys examined here
	 * are in uniform - known - form and the equality degenerates to a plain comparison of all three key components.
	 * The examined key is nevertheless compared against the cluster head and not against its immediate predecessor,
	 * since that is what reproduces the "first key wins as the canonical one" grouping of the hash map this scan
	 * replaced, should the uniformity invariant ever weaken.
	 *
	 * @param referencesStorageContainer An optional container holding the current state of references associated
	 *                                   with an entity. Can be null if there are no references to validate.
	 * @throws ReferenceCardinalityViolatedException If any reference violates its defined cardinality
	 *                                               as specified in the entity schema.
	 */
	private void verifyReferenceCardinalities(
		@Nullable ReferencesStoragePart referencesStorageContainer
	) throws ReferenceCardinalityViolatedException {
		final EntitySchemaContract entitySchema = this.schemaAccessor.get();
		final Map<String, ReferenceSchemaContract> references = entitySchema.getReferences();
		if (references.isEmpty()) {
			return;
		}

		// both lists are lazy to minimize allocations - a valid entity allocates nothing here
		List<CardinalityViolation> violations = null;
		List<CardinalityViolation> duplicateViolations = null;
		final Reference[] cntReferences = referencesStorageContainer == null ?
			null : referencesStorageContainer.getReferences();

		if (cntReferences != null) {
			int index = 0;
			// name of the previously examined run - the runs must be encountered in ascending order
			String previousRunName = null;
			while (index < cntReferences.length) {
				// dropped references are not taken into account at all
				if (!cntReferences[index].exists()) {
					index++;
					continue;
				}

				final String referenceName = cntReferences[index].getReferenceKey().referenceName();
				// verify the premise this scan stands on - the container is expected to be sorted, but the only
				// other place that asserts it (ReferencesStoragePart#assignMissingIdsAndSort) is reached solely when
				// a new reference was inserted; the checks are inlined instead of delegated to Assert, because
				// the message supplier would allocate a capturing lambda on this hot path
				if (previousRunName != null && previousRunName.compareTo(referenceName) >= 0) {
					throw new GenericEvitaInternalError(
						"References of entity `" + this.entityType + "` are not sorted by their name: `" +
							previousRunName + "` is followed by `" + referenceName + "`!"
					);
				}
				previousRunName = referenceName;

				final ReferenceSchemaContract referenceSchema = entitySchema
					.getReferenceOrThrowException(referenceName);
				// skip the entire run of reflected references that are not available
				if (referenceSchema instanceof final ReflectedReferenceSchemaContract rrsc &&
					!rrsc.isReflectedReferenceAvailable()) {
					index = skipReferenceRun(cntReferences, index, referenceName);
					continue;
				}

				final Cardinality cardinality = referenceSchema.getCardinality();
				final boolean duplicatesAllowed = cardinality.allowsDuplicates();
				// number of existing references within the examined run
				int referenceCount = 0;
				// key of the previously examined reference of the run - the keys must not descend within it
				ReferenceKey previousKey = null;
				// head of the currently examined cluster of equal keys within the run and the size of that cluster
				ReferenceKey clusterKey = null;
				int clusterCount = 0;
				while (index < cntReferences.length) {
					final Reference examinedReference = cntReferences[index];
					final ReferenceKey examinedKey = examinedReference.getReferenceKey();
					// the run ends with the first reference of a different name
					if (!referenceName.equals(examinedKey.referenceName())) {
						break;
					}
					// the ordering tripwire replays only the numeric tail of ReferenceKey.FULL_COMPARATOR - both keys
					// belong to the same run, so their names are known to be equal and comparing them again would
					// double the string comparisons of this loop; equal keys are tolerated, since they are exactly
					// what the duplicate detection below reports
					if (previousKey != null) {
						final int pkComparison = Integer.compare(previousKey.primaryKey(), examinedKey.primaryKey());
						if (pkComparison > 0 ||
							(pkComparison == 0 && !previousKey.isUnknownReference() &&
								!examinedKey.isUnknownReference() &&
								previousKey.internalPrimaryKey() > examinedKey.internalPrimaryKey())) {
							throw new GenericEvitaInternalError(
								"References of entity `" + this.entityType + "` are not sorted by their key: `" +
									previousKey + "` is followed by `" + examinedKey + "`!"
							);
						}
					}
					previousKey = examinedKey;
					if (examinedReference.exists()) {
						referenceCount++;
						if (!duplicatesAllowed) {
							if (clusterKey != null && clusterKey.equals(examinedKey)) {
								clusterCount++;
							} else {
								// a new cluster starts here - report the closed one when it contained duplicates
								if (clusterCount > 1) {
									duplicateViolations = addViolation(
										duplicateViolations,
										new CardinalityViolation(referenceName, cardinality, clusterCount, true)
									);
								}
								clusterKey = examinedKey;
								clusterCount = 1;
							}
						}
					}
					index++;
				}
				// close the last cluster of the run
				if (clusterCount > 1) {
					duplicateViolations = addViolation(
						duplicateViolations,
						new CardinalityViolation(referenceName, cardinality, clusterCount, true)
					);
				}
				// the upper limit is verified at the run boundary, where the entire run length is already known;
				// mind that no Cardinality constant declares maximum lower than one, so this branch never fires at
				// present - the effective upper limit check is performed by InitialReferencesBuilder and
				// ExistingReferencesBuilder, which refuse the surplus reference at the moment it is being set
				if (cardinality.getMax() <= 0 && referenceCount > 1) {
					violations = addViolation(
						violations,
						new CardinalityViolation(referenceName, cardinality, referenceCount, false)
					);
				}
			}
		}

		// references that are mandatory, but are not present on the entity at all
		for (final ReferenceSchemaContract examinedSchema : references.values()) {
			final Cardinality cardinality = examinedSchema.getCardinality();
			if (cardinality.getMin() > 0 && !isAnyReferencePresent(cntReferences, examinedSchema)) {
				violations = addViolation(
					violations,
					new CardinalityViolation(examinedSchema.getName(), cardinality, 0, false)
				);
			}
		}

		// duplicates are reported last to keep the original order of the violations in the error message
		if (duplicateViolations != null) {
			if (violations == null) {
				violations = duplicateViolations;
			} else {
				violations.addAll(duplicateViolations);
			}
		}
		if (violations != null) {
			throw new ReferenceCardinalityViolatedException(entitySchema.getName(), violations);
		}
	}

	/**
	 * Returns index of the first reference in the sorted array that follows the contiguous run of references sharing
	 * the passed reference name. When there is no such reference, the length of the array is returned.
	 *
	 * @param sortedReferences references sorted by {@link ReferenceContract#FULL_COMPARATOR}
	 * @param index            index of a reference that belongs to the skipped run
	 * @param referenceName    name of the reference the skipped run consists of
	 * @return index of the first reference behind the run
	 */
	private static int skipReferenceRun(
		@Nonnull Reference[] sortedReferences,
		int index,
		@Nonnull String referenceName
	) {
		int result = index + 1;
		while (result < sortedReferences.length &&
			referenceName.equals(sortedReferences[result].getReferenceKey().referenceName())) {
			result++;
		}
		return result;
	}

	/**
	 * Returns true when the passed sorted array of references contains at least a single existing reference of
	 * the passed schema. The method mirrors the accounting of
	 * {@link #verifyReferenceCardinalities(ReferencesStoragePart)} - dropped references and references of reflected
	 * schemas that are not available are not taken into account.
	 *
	 * The method is called only for references with mandatory cardinality (which are rare) and relies on the fact
	 * that the array is sorted by the reference name in the first place.
	 *
	 * @param sortedReferences references sorted by {@link ReferenceContract#FULL_COMPARATOR}, may be null when
	 *                         the entity has no references container at all
	 * @param referenceSchema  schema of the examined reference
	 * @return true when at least one existing reference of the examined schema is present
	 */
	private static boolean isAnyReferencePresent(
		@Nullable Reference[] sortedReferences,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		if (sortedReferences == null) {
			return false;
		}
		if (referenceSchema instanceof final ReflectedReferenceSchemaContract rrsc &&
			!rrsc.isReflectedReferenceAvailable()) {
			return false;
		}
		final String referenceName = referenceSchema.getName();
		// binary search for the very first reference of the examined name
		int left = 0;
		int right = sortedReferences.length - 1;
		int runStart = -1;
		while (left <= right) {
			final int middle = (left + right) >>> 1;
			final int comparisonResult = sortedReferences[middle].getReferenceKey()
				.referenceName().compareTo(referenceName);
			if (comparisonResult < 0) {
				left = middle + 1;
			} else if (comparisonResult > 0) {
				right = middle - 1;
			} else {
				runStart = middle;
				right = middle - 1;
			}
		}
		if (runStart < 0) {
			return false;
		}
		// the run may consist of dropped references only - scan it for the first existing one
		for (int i = runStart; i < sortedReferences.length; i++) {
			final Reference reference = sortedReferences[i];
			if (!referenceName.equals(reference.getReferenceKey().referenceName())) {
				break;
			}
			if (reference.exists()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Adds the passed violation to the lazily initialized list of violations. The list is created only when the first
	 * violation is found, so that the (overwhelmingly more frequent) valid entity allocates nothing.
	 *
	 * @param violations list of violations collected so far, may be null when no violation was found yet
	 * @param violation  violation to be added to the list
	 * @return the list of violations containing the passed violation
	 */
	@Nonnull
	private static List<CardinalityViolation> addViolation(
		@Nullable List<CardinalityViolation> violations,
		@Nonnull CardinalityViolation violation
	) {
		final List<CardinalityViolation> result = violations == null ? new LinkedList<>() : violations;
		result.add(violation);
		return result;
	}

	/**
	 * Returns stream of containers that were touched and modified by applying mutations. Existing containers are
	 * automatically fetched from the underlying storage and modified, new containers are created on the fly.
	 */
	@Nonnull
	private List<EntityStoragePart> getChangedEntityStorageParts() {
		// allocation-optimized collection of the changed containers (avoids the nested Stream pipeline)
		final List<EntityStoragePart> dirtyParts = new ArrayList<>(8);
		addIfDirty(dirtyParts, this.getEntityStorageContainer());
		addIfDirty(dirtyParts, this.pricesContainer);
		addIfDirty(dirtyParts, this.globalAttributesStorageContainer);
		addIfDirty(dirtyParts, this.referencesStorageContainer);
		if (this.languageSpecificAttributesContainer != null) {
			for (final AttributesStoragePart part : this.languageSpecificAttributesContainer.values()) {
				addIfDirty(dirtyParts, part);
			}
		}
		if (this.associatedDataContainers != null) {
			for (final AssociatedDataStoragePart part : this.associatedDataContainers.values()) {
				addIfDirty(dirtyParts, part);
			}
		}
		return dirtyParts;
	}

	/**
	 * Adds the given storage part to the target list when it is not {@code null} and has been changed.
	 *
	 * @param target the list to add the part to
	 * @param part   the storage part to add, may be {@code null}
	 */
	private static void addIfDirty(@Nonnull List<EntityStoragePart> target, @Nullable EntityStoragePart part) {
		if (part != null && part.isDirty()) {
			target.add(part);
		}
	}

	/**
	 * Returns either existing {@link EntityStoragePart} or creates brand new container.
	 */
	@Nonnull
	private EntityBodyStoragePart getEntityStorageContainer() {
		// if entity represents first version we need to forcefully create entity container object
		this.entityContainer = this.entityContainer == null
			? new EntityBodyStoragePart(this.entityPrimaryKey) : this.entityContainer;
		return this.entityContainer;
	}

	/**
	 * Method processes attribute related mutations by applying create/update/delete operations in
	 * {@link AttributesStoragePart#getAttributes()}. The appropriate storage part is located by information about
	 * locale in passed `localMutation` argument.
	 */
	private void updateAttributes(@Nonnull EntitySchema entitySchema, @Nonnull AttributeMutation localMutation) {
		final AttributeKey attributeKey = localMutation.getAttributeKey();
		// resolved once per attribute mutation - the Optional-returning variant would allocate per resolution
		final AttributeSchemaContract attributeDefinition = entitySchema.getAttributeOrNull(
			attributeKey.attributeName()
		);
		if (attributeDefinition == null) {
			throw new EvitaInvalidUsageException(
				"Attribute `" + attributeKey.attributeName() +
					"` is not known for entity `" + entitySchema.getName() + "`."
			);
		}
		// get or create the locale-specific attributes container, or the locale-agnostic (global) one
		final Locale attributeLocale = attributeKey.locale();
		final AttributesStoragePart attributesStorageContainer = attributeLocale != null
			? getAttributeStoragePart(this.entityType, this.entityPrimaryKey, attributeLocale)
			: getAttributeStoragePart(this.entityType, this.entityPrimaryKey);

		// now replace the attribute contents in the container
		attributesStorageContainer.upsertAttribute(
			attributeKey, attributeDefinition, attributeValue -> localMutation.mutateLocal(entitySchema, attributeValue)
		);

		// change in entity parts also change the entity itself (we need to update the version)
		if (attributesStorageContainer.isDirty()) {
			getEntityStoragePart(this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST).setDirty(true);
		}

		recomputeLanguageOnAttributeUpdate(localMutation);
	}

	/**
	 * Method processes associated data related mutations by applying create/update/delete operations with particular
	 * {@link AssociatedDataStoragePart} located by the {@link AssociatedDataKey}.
	 */
	private void updateAssociatedData(
		@Nonnull EntitySchemaContract entitySchema, @Nonnull AssociatedDataMutation localMutation
	) {
		final AssociatedDataKey associatedDataKey = localMutation.getAssociatedDataKey();
		// get or create associated data container
		final AssociatedDataStoragePart associatedDataStorageContainer = getAssociatedDataStoragePart(
			this.entityType, this.entityPrimaryKey, associatedDataKey
		);
		final AssociatedDataValue mutatedValue =
			localMutation.mutateLocal(entitySchema, associatedDataStorageContainer.getValue());
		// add associated data key to entity set to allow lazy fetching by the key
		final boolean localesChanged;
		if (mutatedValue.exists()) {
			localesChanged = this.entityContainer.addAssociatedDataKey(associatedDataKey);
		} else {
			localesChanged = this.entityContainer.removeAssociatedDataKey(associatedDataKey);
		}
		// now replace the associated data in the container
		associatedDataStorageContainer.replaceAssociatedData(mutatedValue);

		// change in entity parts also change the entity itself (we need to update the version)
		if (associatedDataStorageContainer.isDirty()) {
			getEntityStoragePart(this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST).setDirty(true);
		}

		// recompute entity languages (this affect the related index)
		if (localesChanged) {
			if (mutatedValue.exists()) {
				Assert.isPremiseValid(associatedDataKey.locale() != null, "Locale must not be null!");
				registerAddedLocale(associatedDataKey.locale(), EnumSet.of(LocaleScope.ENTITY));
			} else {
				Assert.isPremiseValid(associatedDataKey.locale() != null, "Locale must not be null!");
				registerRemovedLocale(associatedDataKey.locale(), EnumSet.of(LocaleScope.ENTITY));
			}
		}
	}

	/**
	 * Applies a reference mutation and records the duplicate and scope checks needed after the local batch.
	 *
	 * @param entitySchema schema of the entity holding the reference
	 * @param localMutation reference mutation to apply
	 */
	private void updateReferences(@Nonnull EntitySchema entitySchema, @Nonnull ReferenceMutation<?> localMutation) {
		// get or create references container
		final ReferencesStoragePart referencesStorageCnt = getReferencesStoragePart(this.entityType, this.entityPrimaryKey);
		// replace or add the mutated reference in the container
		final ReferenceKey referenceKey = localMutation.getReferenceKey();
		// resolve the reference schema once - the very same name was previously looked up up to three times per
		// mutation (twice from a supplier, once for the cardinality check, once more when removing the reference).
		// The resolution is now eager on every branch; a reference whose name is unknown to the schema cannot be
		// stored in the first place, so this only moves an unreachable failure earlier
		final ReferenceSchema referenceSchema = entitySchema.getReferenceOrThrowException(referenceKey.referenceName());
		final boolean allowsDuplicates = referenceSchema.getCardinality().allowsDuplicates();
		if (allowsDuplicates) {
			if (this.touchedDuplicateReferenceTargets == null) {
				this.touchedDuplicateReferenceTargets = CollectionUtils.createHashMap(2);
			}
			this.touchedDuplicateReferenceTargets
				.computeIfAbsent(referenceKey.referenceName(), name -> new IntHashSet(2))
				.add(referenceKey.primaryKey());
		}
		final MissingReferenceBehavior missingReferenceBehavior =
			referenceSchema instanceof ReflectedReferenceSchemaContract ?
				MissingReferenceBehavior.ACCEPT_INTERNAL_KEY : MissingReferenceBehavior.GENERATE_NEW_INTERNAL_KEY;
		final ReferenceContract updatedReference;
		if (referenceKey.isKnownInternalPrimaryKey() || referenceKey.isNewReference()) {
			updatedReference = referencesStorageCnt.replaceOrAddReference(
				referenceKey,
				referenceContract -> localMutation.mutateLocal(entitySchema, referenceContract),
				() -> missingReferenceBehavior
			);
		} else if (allowsDuplicates) {
			throw new InvalidMutationException(
				"Reference `" + referenceKey.referenceName() + "` in entity `" + entitySchema.getName() + "` allows duplicates. " +
					"It's not possible to modify it without providing identification using reference key with internal id!"
			);
		} else {
			updatedReference = referencesStorageCnt.replaceOrAddReference(
				referenceKey,
				referenceContract -> localMutation.mutateLocal(entitySchema, referenceContract),
				() -> missingReferenceBehavior
			);
		}
		// change in entity parts also change the entity itself (we need to update the version)
		if (referencesStorageCnt.isDirty()) {
			getEntityStoragePart(this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST).setDirty(true);
		}
		// recompute languages
		if (localMutation instanceof ReferenceAttributeMutation referenceAttributesUpdateMutation) {
			recomputeLanguageOnAttributeUpdate(referenceAttributesUpdateMutation.getAttributeMutation());
		} else if (localMutation instanceof RemoveReferenceMutation) {
			if (this.changingExistingEntityScope) {
				final ReferenceKey removedKey = updatedReference.getReferenceKey();
				if (canTrackScopeRetirement(removedKey, referenceSchema)) {
					getReferenceKeyManager().registerScopeRetirement(
						removedKey, referenceSchema instanceof ReflectedReferenceSchema
					);
				}
			}
			removeEntireReference(updatedReference, referenceSchema);
		} else if (this.changingExistingEntityScope && localMutation instanceof InsertReferenceMutation &&
			canTrackScopeRetirement(referenceKey, referenceSchema)) {
			getReferenceKeyManager().registerPositiveInsert(referenceKey);
		}
	}

	/**
	 * Decides whether an insert or removal applied during a scope move is recorded for reconciliation: only a row with
	 * a known key whose relation has a counterpart qualifies, and recording stops once the scope change starts
	 * propagating. The storage mutation loop records them because raw upserts can place reference changes before the
	 * scope mutation.
	 *
	 * @param key exact key of the inserted or removed reference
	 * @param schema schema of the changed reference
	 * @return whether the key can identify a pre-existing pair that may need scope reconciliation
	 */
	private boolean canTrackScopeRetirement(@Nonnull ReferenceKey key, @Nonnull ReferenceSchema schema) {
		return key.isKnownInternalPrimaryKey() && !this.scopeOrRemovalPropagated &&
			findCounterpartSchema(this.catalogSchemaAccessor.get(), schema) != null;
	}

	/**
	 * Resolves the other side of a reference before recording or reconciling its retirement.
	 *
	 * @param catalogSchema catalog owning both entity schemas
	 * @param referenceSchema schema of the edited reference
	 * @return the counterpart schema, or null when the relation has no counterpart
	 */
	@Nullable
	private ReferenceSchema findCounterpartSchema(
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull ReferenceSchema referenceSchema
	) {
		final EntitySchema target = catalogSchema.getEntitySchema(referenceSchema.getReferencedEntityType())
			.map(it -> ((EntitySchemaDecorator) it).getDelegate())
			.orElse(null);
		if (target == null) {
			return null;
		}
		return referenceSchema instanceof ReflectedReferenceSchema mirror ?
			target.getReferenceOrThrowException(mirror.getReflectedReferenceName()) :
			target.getReflectedReferenceFor(this.entityType, referenceSchema.getName()).orElse(null);
	}

	/**
	 * Method processes mutation where {@link EntityBodyStoragePart#getParent()} is modified. It replaces
	 * original container preserving all data but changing the hierarchy placement in it.
	 */
	private void updateParent(@Nonnull EntitySchemaContract entitySchema, @Nonnull ParentMutation localMutation) {
		// get entity container
		final EntityBodyStoragePart entityStorageContainer = getEntityStoragePart(
			this.entityType, this.entityPrimaryKey, this.requiresExisting
		);
		// update hierarchical placement there
		entityStorageContainer.setParent(
			localMutation.mutateLocal(
					entitySchema,
					ofNullable(entityStorageContainer.getParent())
						.map(OptionalInt::of)
						.orElseGet(OptionalInt::empty)
				)
				.stream().boxed().findAny()
				.orElse(null)
		);
	}

	/**
	 * Method processes price related mutations by applying create/update/delete operations in
	 * {@link PricesStoragePart#getPrices()}.
	 */
	private void updatePriceIndex(@Nonnull EntitySchemaContract entitySchema, @Nonnull PriceMutation localMutation) {
		// get or create prices container
		final PricesStoragePart pricesStorageContainer = getPriceStoragePart(this.entityType, this.entityPrimaryKey);
		// add or replace price in the container
		pricesStorageContainer.replaceOrAddPrice(
			localMutation.getPriceKey(),
			priceContract -> {
				final PriceContract mutatedPrice = localMutation.mutateLocal(entitySchema, priceContract);
				// a price that starts to exist or moves to another validity or inner record may compete with another
				// price - see verifyPricesNotAmbiguous; an upsert that changes the amounts only cannot
				if (mutatedPrice.exists() &&
					PriceAmbiguityVerifier.isAddedOrMoved(
						priceContract, mutatedPrice.validity(), mutatedPrice.innerRecordId()
					)) {
					if (this.touchedPriceKeys == null) {
						this.touchedPriceKeys = new ArrayList<>(4);
					}
					this.touchedPriceKeys.add(localMutation.getPriceKey());
				}
				return mutatedPrice;
			},
			priceKey -> {
				final Integer assignedPriceId = this.assignedInternalPriceIdIndex == null
					? null : this.assignedInternalPriceIdIndex.get(priceKey);
				return assignedPriceId == null ? this.priceInternalIdSupplier.getAsInt() : assignedPriceId;
			}
		);
		// change in entity parts also change the entity itself (we need to update the version)
		if (pricesStorageContainer.isDirty()) {
			getEntityStoragePart(this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST).setDirty(true);
		}
	}

	/**
	 * Method processes mutation where {@link PricesStoragePart#getPriceInnerRecordHandling()} is modified. It replaces
	 * original container preserving all prices but changing the price handling mode in it.
	 */
	private void updatePrices(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull SetPriceInnerRecordHandlingMutation localMutation
	) {
		// get or create prices container
		final PricesStoragePart pricesStorageContainer = getPriceStoragePart(this.entityType, this.entityPrimaryKey);
		// update price inner record handling in it - we have to mock the Prices virtual container for this operation
		final PricesContract mutatedPrices = localMutation.mutateLocal(
			entitySchema,
			new Prices(
				entitySchema,
				pricesStorageContainer.getVersion(),
				Collections.emptyList(),
				pricesStorageContainer.getPriceInnerRecordHandling()
			)
		);
		if (pricesStorageContainer.getPriceInnerRecordHandling() != mutatedPrices.getPriceInnerRecordHandling()) {
			this.priceInnerRecordHandlingChanged = true;
		}
		pricesStorageContainer.setPriceInnerRecordHandling(mutatedPrices.getPriceInnerRecordHandling());
		// change in entity parts also change the entity itself (we need to update the version)
		if (pricesStorageContainer.isDirty()) {
			getEntityStoragePart(this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST).setDirty(true);
		}
	}

	/**
	 * Updates the scope of the given entity schema based on the provided mutation.
	 *
	 * @param entitySchema           The entity schema contract representing the entity whose scope is to be updated.
	 * @param setEntityScopeMutation The mutation object containing the logic to update the entity's scope.
	 */
	private void updateEntityScope(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull SetEntityScopeMutation setEntityScopeMutation
	) {
		final EntityBodyStoragePart entityStorageContainer = getEntityStorageContainer();
		final Scope newScope = setEntityScopeMutation.mutateLocal(entitySchema, entityStorageContainer.getScope());
		entityStorageContainer.setScope(newScope);
	}

	/**
	 * Method processes mutation that removes entire reference - we must then recompute attribute related locales for
	 * the entity. The relation removal might affect the set of locales the entity posses.
	 *
	 * @param updatedReference body of the removed reference
	 */
	private void removeEntireReference(
		@Nonnull ReferenceContract updatedReference,
		@Nonnull ReferenceSchema referenceSchema
	) {
		final ReferencesStoragePart referencesStoragePart = getReferencesStoragePart(this.entityType, this.entityPrimaryKey);

		// register removed reference key and its representative attribute values
		getReferenceKeyManager().registerRemovedReference(
			updatedReference.getReferenceKey(),
			referenceSchema.getRepresentativeAttributeDefinition().getRepresentativeValues(updatedReference)
		);

		updatedReference.getAttributeLocales().forEach(locale -> {
			final AttributesStoragePart attributeStoragePart = getAttributeStoragePart(
				this.entityType, this.entityPrimaryKey, locale
			);
			if (attributeStoragePart.isEmpty() && !referencesStoragePart.isLocalePresent(locale)) {
				final EntityBodyStoragePart ebsp = getEntityStoragePart(
					this.entityType, this.entityPrimaryKey, EntityExistence.MUST_EXIST
				);
				final LocaleModificationResult localeModificationResult = ebsp.removeAttributeLocale(locale);
				if (localeModificationResult.anyChangeOccurred()) {
					this.localesIdentityHash++;
					final EnumSet<LocaleScope> scopesAffected = EnumSet.noneOf(LocaleScope.class);
					if (localeModificationResult.attributeLocalesChanged()) {
						scopesAffected.add(LocaleScope.ATTRIBUTE);
					}
					if (localeModificationResult.entityLocalesChanged()) {
						scopesAffected.add(LocaleScope.ENTITY);
					}
					registerRemovedLocale(locale, scopesAffected);
				}
			}
		});
	}

	/**
	 * Registers a new locale with the specified scopes. If the locale already exists in the
	 * removed locales with overlapping scopes, those scopes are removed from both the added
	 * and removed locales. Updates the internal data structures for added and removed locales
	 * accordingly.
	 *
	 * @param locale the locale to be registered; must not be null
	 * @param scopes the set of locale scopes associated with the locale; must not be null
	 */
	private void registerAddedLocale(@Nonnull Locale locale, @Nonnull EnumSet<LocaleScope> scopes) {
		if (this.addedLocales == null) {
			this.addedLocales = new HashMap<>(16);
		}
		final EnumSet<LocaleScope> addedScopes = EnumSet.copyOf(scopes);
		if (this.removedLocales != null) {
			final EnumSet<LocaleScope> removedScopes = this.removedLocales.get(locale);
			if (removedScopes != null) {
				// overlapping scopes - remove them from both sets
				addedScopes.removeAll(removedScopes);
				removedScopes.removeAll(scopes);
				if (removedScopes.isEmpty()) {
					this.removedLocales.remove(locale);
				}
				if (this.removedLocales.isEmpty()) {
					this.removedLocales = null;
				}
			}
		}
		if (!addedScopes.isEmpty()) {
			this.addedLocales.compute(
				locale,
				(key, existingScopes) -> {
					if (existingScopes == null) {
						return addedScopes;
					} else {
						existingScopes.addAll(addedScopes);
						return existingScopes;
					}
				}
			);
		}
	}

	/**
	 * Registers a locale as removed by associating it with a specific set of scopes.
	 * Handles the internal adjustment of added and removed locales to ensure consistency.
	 *
	 * @param locale the locale to be marked as removed, must not be null
	 * @param scopes the set of scopes associated with the removed locale, must not be null
	 */
	private void registerRemovedLocale(@Nonnull Locale locale, @Nonnull EnumSet<LocaleScope> scopes) {
		if (this.removedLocales == null) {
			this.removedLocales = new HashMap<>(16);
		}
		final EnumSet<LocaleScope> removedScopes = EnumSet.copyOf(scopes);
		if (this.addedLocales != null) {
			final EnumSet<LocaleScope> addedScopes = this.addedLocales.get(locale);
			if (addedScopes != null) {
				// overlapping scopes - remove them from both sets
				removedScopes.removeAll(addedScopes);
				addedScopes.removeAll(scopes);
				if (addedScopes.isEmpty()) {
					this.addedLocales.remove(locale);
				}
				if (this.addedLocales.isEmpty()) {
					this.addedLocales = null;
				}
			}
		}
		if (!removedScopes.isEmpty()) {
			this.removedLocales.compute(
				locale,
				(key, existingScopes) -> {
					if (existingScopes == null) {
						return removedScopes;
					} else {
						existingScopes.addAll(removedScopes);
						return existingScopes;
					}
				}
			);
		}
	}

	/**
	 * The CreateMode enum represents the various modes of implicit reference mutations instantiation regarding
	 * the reflected reference schemas.
	 */
	private enum CreateMode {
		/**
		 * When source reference and reflected reference schemas are both indexed in respective scopes, and one
		 * reference is missing, new {@link InsertReferenceMutation} is created.
		 */
		INSERT_MISSING,
		/**
		 * When either source reference or reflected reference schemas is not indexed in respective scopes, and
		 * reflected reference exists, new {@link RemoveReferenceMutation} is created.
		 */
		REMOVE_NON_INDEXED,
		/**
		 * All existing reflected references trigger respective {@link RemoveReferenceMutation} creation.
		 */
		REMOVE_ALL_EXISTING
	}

	/**
	 * Local interface for handling missing attributes.
	 */
	private interface MissingAttributeHandler {

		/**
		 * Accepts the missing attribute information and processes it accordingly.
		 *
		 * @param defaultValue set by attribute schema
		 * @param nullable     true if attribute can be NULL according to attribute schema
		 * @param attributeKey the key of the missing attribute
		 */
		void accept(
			@Nullable Serializable defaultValue,
			boolean nullable,
			@Nonnull AttributeKey attributeKey
		);

	}

	/**
	 * Represents a combination of a primary reference key and its associated representative attribute values.
	 *
	 * This record is used to encapsulate a unique reference to an entity identified by a reference key,
	 * along with a set of serialized representative attribute values that further describe or qualify the entity.
	 *
	 * @param referenceKey A non-null reference key uniquely identifying the entity.
	 * @param representativeAttributeValues A non-null array of serializable values that represent
	 *                                      additional attribute information associated with the entity.
	 */
	private record PrimaryReferenceKeyWithRepresentativeAttributes(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Serializable[] representativeAttributeValues
	) {}

	/**
	 * Internal class that manages reference keys and their lifecycle during entity mutation operations.
	 * This class encapsulates the state and operations related to:
	 *
	 * - Assigned primary keys - mapping from original to newly assigned reference keys
	 * - Created reference keys - references whose attributes creation propagation copies to the counterpart: those
	 *   inserted in the current mutation and existing ones whose counterpart a scope change recreates
	 * - Removed reference keys - tracking which references were removed in the current mutation
	 * - Removed representable reference keys - tracking removed references with their representative attributes
	 *
	 * When the upsert moves an existing entity, it also holds the scope reconciliation state: the rows retired from
	 * their pre-move pairs and the keys the batch inserted, the self-counterpart and counterpart removals already
	 * queued, the replacement mirrors with their primaries, and the mirrors whose attribute check is deferred.
	 *
	 * All data structures are allocated lazily to minimize memory footprint when not needed.
	 */
	private static class ReferenceKeyManager {
		/**
		 * Maps comparable reference keys (without internal PK) to their assigned reference keys (with internal PK).
		 * Allocated lazily when reference storage container assigns internal PKs.
		 */
		private Map<ComparableReferenceKey, ReferenceKey> assignedPrimaryKeys;

		/**
		 * Maps references whose attributes are copied by creation propagation to their original keys.
		 * Includes new references and existing references selected for counterpart recreation on a scope change.
		 * The map keys always have known internal primary keys.
		 */
		private Map<ReferenceKey, ReferenceKey> createdReferenceKeys;

		/**
		 * Contains reference keys that were removed in the current mutation.
		 * Allocated lazily when first reference is removed.
		 */
		private Set<ReferenceKey> removedReferenceKeys;

		/**
		 * Concrete keys inserted by the batch. A subsequent removal of one of these may be transient.
		 */
		private Set<ReferenceKey> positiveInsertKeys;
		/**
		 * Concrete keys actually retired from the pre-batch reflected pairs.
		 */
		private Set<ReferenceKey> scopeRetiredReferenceKeys;
		/**
		 * Reference names and targets touched by a retirement, materialized on the first group lookup and never
		 * rebuilt. That is safe because retirements are recorded only until the scope change starts propagating, and
		 * the lookups happen during that propagation.
		 */
		private Set<ReferenceKey> scopeRetiredReferenceGroups;
		/**
		 * Whether a retired row was a mirror and can have an explicit replacement.
		 */
		private boolean scopeRetiredMirror;

		/**
		 * Full keys of self-counterparts whose explicit removal is queued during scope reconciliation.
		 */
		private Set<ReferenceKey> pendingSelfRemovals;

		/**
		 * Replacement mirrors with a queued discard or an attribute copy from an explicit self primary. Cleared at the
		 * end of each {@link ContainerizedLocalMutationExecutor#popImplicitMutations(List, EnumSet)}.
		 */
		private Set<ReferenceKey> deferredMirrorAttributeChecks;

		/**
		 * Full keys of counterpart rows whose removal is queued, grouped by the entity storing them.
		 */
		private Map<EntityReference, Set<ReferenceKey>> pendingCounterpartRemovals;

		/**
		 * Replacement mirror keys mapped to primary keys, which may await assignment in a counterpart batch.
		 */
		private Map<ReferenceKey, ReferenceKey> mirrorReplacements;

		/**
		 * Sequence for generated temporary primary keys, initialized on the first replacement.
		 */
		private int nextReplacementKey;

		/**
		 * Contains representative reference keys (reference key + representative attributes) that were removed.
		 * Used for tracking removed references with their distinguishing attribute values.
		 * Allocated lazily when first reference is removed.
		 */
		private Set<RepresentativeReferenceKey> removedRepresentableReferenceKeys;

		/**
		 * Processes the assigned primary keys returned from reference storage container after sorting and ID assignment.
		 * Creates reverse mapping from newly assigned keys to original keys for lookup during mutation propagation.
		 *
		 * @param assignedKeys map of comparable keys to their assigned reference keys with internal PKs
		 * @param scopeMove whether a later reconciliation can still assign a mirror key
		 */
		void processAssignedPrimaryKeys(
			@Nonnull Map<ComparableReferenceKey, ReferenceKey> assignedKeys,
			boolean scopeMove
		) {
			if (assignedKeys.isEmpty()) {
				this.createdReferenceKeys = this.createdReferenceKeys == null ?
					Collections.emptyMap() : this.createdReferenceKeys;
				if (!scopeMove && this.assignedPrimaryKeys == null) {
					this.assignedPrimaryKeys = Collections.emptyMap();
				}
			} else {
				this.createdReferenceKeys = this.createdReferenceKeys == null || this.createdReferenceKeys.isEmpty() ?
					CollectionUtils.createHashMap(assignedKeys.size()) : this.createdReferenceKeys;
				if (this.assignedPrimaryKeys == null || this.assignedPrimaryKeys.isEmpty()) {
					this.assignedPrimaryKeys = new HashMap<>(assignedKeys);
				} else {
					this.assignedPrimaryKeys.putAll(assignedKeys);
				}
				for (Entry<ComparableReferenceKey, ReferenceKey> entry : assignedKeys.entrySet()) {
					final ReferenceKey key = entry.getValue();
					final ReferenceKey assignedKey = entry.getKey().referenceKey();
					Assert.isPremiseValid(
						key.isKnownInternalPrimaryKey(),
						"Assigned reference key " + key + " must have known internal primary key!"
					);
					this.createdReferenceKeys.put(key, assignedKey);
				}
			}
		}

		/**
		 * Marks a reference selected for counterpart recreation so its attributes are copied by creation propagation.
		 *
		 * @param referenceKey assigned key of the reference whose counterpart is being recreated
		 * @throws GenericEvitaInternalError if the reference key has no assigned internal primary key
		 */
		void markReferenceForCreationPropagation(@Nonnull ReferenceKey referenceKey) {
			Assert.isPremiseValid(
				referenceKey.isKnownInternalPrimaryKey(),
				"Reference key " + referenceKey + " must have known internal primary key!"
			);
			if (this.createdReferenceKeys == null || this.createdReferenceKeys.isEmpty()) {
				this.createdReferenceKeys = CollectionUtils.createHashMap(8);
			}
			this.createdReferenceKeys.putIfAbsent(referenceKey, referenceKey);
		}

		/**
		 * Handles reference key reassignment during reflected reference internal PK replacement.
		 * Updates both created and assigned key mappings to reflect the new internal PK.
		 *
		 * @param oldKey the old reference key before reassignment
		 * @param newKey the new reference key with updated internal PK
		 * @param scopeMove whether the rekeying may be the first assignment of the upsert
		 */
		void reassignReferenceKey(@Nonnull ReferenceKey oldKey, @Nonnull ReferenceKey newKey, boolean scopeMove) {
			if (this.createdReferenceKeys != null && !this.createdReferenceKeys.isEmpty()) {
				final ReferenceKey originalValue = this.createdReferenceKeys.remove(oldKey);
				if (originalValue != null) {
					Assert.isPremiseValid(
						newKey.isKnownInternalPrimaryKey(),
						"Reassigned reference key " + newKey + " must have known internal primary key!"
					);
					this.createdReferenceKeys.put(newKey, originalValue);
					if (scopeMove && this.assignedPrimaryKeys == null) {
						this.assignedPrimaryKeys = CollectionUtils.createHashMap(8);
					}
					if (this.assignedPrimaryKeys != null) {
						this.assignedPrimaryKeys.put(new ComparableReferenceKey(originalValue), newKey);
					}
				}
			}
		}

		/**
		 * Checks whether creation propagation supplies the counterpart's attributes in the current mutation.
		 *
		 * @param referenceKey the reference key to check
		 * @return whether the reference was inserted or its missing counterpart is being recreated
		 */
		boolean isReferenceMarkedForCreationPropagation(@Nonnull ReferenceKey referenceKey) {
			return this.createdReferenceKeys != null && this.createdReferenceKeys.containsKey(referenceKey);
		}

		/**
		 * Checks whether a reference key remains eligible after recording explicit removals.
		 *
		 * @param referenceKey the reference key to check
		 * @return true if the key has not been recorded as removed in the current mutation
		 */
		boolean isReferenceKeyNotRemoved(@Nonnull ReferenceKey referenceKey) {
			return this.removedReferenceKeys == null || !this.removedReferenceKeys.contains(referenceKey);
		}

		/**
		 * Records a self-counterpart removal so remaining scope passes can skip the same row.
		 *
		 * @param referenceKey full key of the surviving self-counterpart selected for removal
		 * @return true when this is the first removal scheduled for the key
		 */
		boolean registerPendingSelfRemoval(@Nonnull ReferenceKey referenceKey) {
			if (this.pendingSelfRemovals == null) {
				this.pendingSelfRemovals = CollectionUtils.createHashSet(8);
			}
			return this.pendingSelfRemovals.add(referenceKey);
		}

		/**
		 * @return true when explicit propagation has queued a self-counterpart removal
		 */
		boolean hasPendingSelfRemovals() {
			return this.pendingSelfRemovals != null;
		}

		/**
		 * @param referenceKey full key of the local row being reconciled
		 * @return true when explicit propagation has already queued removal of this row
		 */
		boolean isSelfRemovalPending(@Nonnull ReferenceKey referenceKey) {
			return this.pendingSelfRemovals != null && this.pendingSelfRemovals.contains(referenceKey);
		}

		/**
		 * @param mirrorKey exact key of the mirror that will be discarded or inherit explicit primary values
		 */
		void deferMirrorAttributeCheck(@Nonnull ReferenceKey mirrorKey) {
			if (this.deferredMirrorAttributeChecks == null) {
				this.deferredMirrorAttributeChecks = CollectionUtils.createHashSet(4);
			}
			this.deferredMirrorAttributeChecks.add(mirrorKey);
		}

		/**
		 * @param key exact key of the row under verification
		 * @return whether verification should wait until the generated batch has applied
		 */
		boolean isMirrorAttributeCheckDeferred(@Nonnull ReferenceKey key) {
			return this.deferredMirrorAttributeChecks != null && this.deferredMirrorAttributeChecks.contains(key);
		}

		/**
		 * @param key concrete key of an insertion that may be removed later in the batch
		 */
		void registerPositiveInsert(@Nonnull ReferenceKey key) {
			if (this.positiveInsertKeys == null) {
				this.positiveInsertKeys = CollectionUtils.createHashSet(4);
			}
			this.positiveInsertKeys.add(key);
		}

		/**
		 * @param key assigned key of a live candidate in the current storage part
		 * @return whether the current upsert inserted the candidate using a temporary or a concrete key
		 */
		boolean isInsertedDuringScopeChange(@Nonnull ReferenceKey key) {
			return isReferenceMarkedForCreationPropagation(key) ||
				(this.positiveInsertKeys != null && this.positiveInsertKeys.contains(key));
		}

		/**
		 * Records a removed row as retired from its pre-move pair. A key this batch inserted itself is not a
		 * retirement and is ignored.
		 *
		 * @param key concrete key of a row that was live just before removal
		 * @param mirror whether the retired row is on the mirror side
		 */
		void registerScopeRetirement(@Nonnull ReferenceKey key, boolean mirror) {
			if (this.positiveInsertKeys != null && this.positiveInsertKeys.contains(key)) {
				return;
			}
			if (this.scopeRetiredReferenceKeys == null) {
				this.scopeRetiredReferenceKeys = CollectionUtils.createHashSet(4);
			}
			this.scopeRetiredReferenceKeys.add(key);
			this.scopeRetiredMirror |= mirror;
		}

		/**
		 * @param key full storage key or generic key of an explicit removal
		 * @return whether the batch retired the row or, for a generic key, its unique row
		 */
		boolean isScopeRetiredReference(@Nonnull ReferenceKey key) {
			return !key.isNewReference() && this.scopeRetiredReferenceKeys != null &&
				this.scopeRetiredReferenceKeys.contains(key);
		}

		/**
		 * @param group reference name and target entity of the row being reconciled
		 * @return whether the upsert retired an existing row in that group
		 */
		boolean hasScopeRetirementInGroup(@Nonnull ReferenceKey group) {
			if (this.scopeRetiredReferenceKeys == null) {
				return false;
			}
			if (this.scopeRetiredReferenceGroups == null) {
				this.scopeRetiredReferenceGroups = CollectionUtils.createHashSet(this.scopeRetiredReferenceKeys.size());
				for (final ReferenceKey key : this.scopeRetiredReferenceKeys) {
					this.scopeRetiredReferenceGroups.add(new ReferenceKey(key.referenceName(), key.primaryKey()));
				}
			}
			final ReferenceKey groupKey = group.isUnknownReference() ?
				group : new ReferenceKey(group.referenceName(), group.primaryKey());
			return this.scopeRetiredReferenceGroups.contains(groupKey);
		}

		/**
		 * @param entityType collection holding the counterpart
		 * @param entityPk entity holding the counterpart
		 * @param key exact counterpart key
		 * @return whether this is the first removal queued for the row
		 */
		boolean registerPendingCounterpartRemoval(@Nonnull String entityType, int entityPk, @Nonnull ReferenceKey key) {
			if (this.pendingCounterpartRemovals == null) {
				this.pendingCounterpartRemovals = CollectionUtils.createHashMap(4);
			}
			return this.pendingCounterpartRemovals.computeIfAbsent(
				new EntityReference(entityType, entityPk), it -> CollectionUtils.createHashSet(4)
			).add(key);
		}

		/**
		 * @param entityType collection holding the counterpart
		 * @param entityPk entity holding the counterpart
		 * @param key exact counterpart key
		 * @return whether removal is queued for the row
		 */
		boolean isCounterpartRemovalPending(@Nonnull String entityType, int entityPk, @Nonnull ReferenceKey key) {
			if (this.pendingCounterpartRemovals == null) {
				return false;
			}
			final Set<ReferenceKey> removals =
				this.pendingCounterpartRemovals.get(new EntityReference(entityType, entityPk));
			return removals != null && removals.contains(key);
		}

		/**
		 * @param primaryGroup name and target of the primary to insert
		 * @return a temporary key distinct from any key supplied by the caller for the same primary
		 */
		@Nonnull
		ReferenceKey newReplacementPrimaryKey(@Nonnull ReferenceKey primaryGroup) {
			if (this.nextReplacementKey == 0) {
				this.nextReplacementKey = Integer.MIN_VALUE;
			}
			ReferenceKey key;
			do {
				key = new ReferenceKey(
					primaryGroup.referenceName(), primaryGroup.primaryKey(), this.nextReplacementKey++
				);
			} while (getAssignedReferenceKey(key).isKnownInternalPrimaryKey());
			return key;
		}

		/**
		 * @param mirrorKey assigned key of the explicitly inserted mirror
		 * @param primaryKey key of the matching primary, which may still be temporary
		 */
		void registerMirrorReplacement(@Nonnull ReferenceKey mirrorKey, @Nonnull ReferenceKey primaryKey) {
			if (this.mirrorReplacements == null) {
				this.mirrorReplacements = CollectionUtils.createHashMap(4);
			}
			this.mirrorReplacements.put(mirrorKey, primaryKey);
		}

		/**
		 * @return whether any retained replacement mirrors need to be rekeyed
		 */
		boolean hasMirrorReplacements() {
			return this.mirrorReplacements != null;
		}

		/**
		 * @return replacement mirror keys mapped to their primary keys, or an empty map when none were registered
		 */
		@Nonnull
		Map<ReferenceKey, ReferenceKey> getMirrorReplacements() {
			return this.mirrorReplacements == null ? Collections.emptyMap() : this.mirrorReplacements;
		}

		/**
		 * Forgets the replacement mirrors once their keys have been copied from the applied primaries.
		 */
		void clearMirrorReplacements() {
			this.mirrorReplacements = null;
		}

		/**
		 * @return whether the upsert retired any row from its pre-move pair
		 */
		boolean hasScopeRetirements() {
			return this.scopeRetiredReferenceKeys != null;
		}

		/**
		 * @return whether a retired row was on the mirror side and may have an explicit replacement
		 */
		boolean hasScopeRetiredMirror() {
			return this.scopeRetiredMirror;
		}

		/**
		 * Ends the deferral of mirror attribute checks registered for the current batch.
		 */
		void clearDeferredMirrorAttributeChecks() {
			this.deferredMirrorAttributeChecks = null;
		}

		/**
		 * @param mirrorKey assigned key of the mirror
		 * @return whether the replacement pass already handled the mirror
		 */
		boolean isMirrorHandled(@Nonnull ReferenceKey mirrorKey) {
			return isSelfRemovalPending(mirrorKey) ||
				(this.mirrorReplacements != null && this.mirrorReplacements.containsKey(mirrorKey));
		}

		/**
		 * @param key in-flight primary key of a self reference
		 * @return whether removal is queued or an explicit replacement mirror has already been paired with it
		 */
		boolean isSelfPrimaryHandled(@Nonnull ReferenceKey key) {
			if (isSelfRemovalPending(key)) {
				return true;
			}
			if (this.mirrorReplacements != null) {
				for (final ReferenceKey primaryKey : this.mirrorReplacements.values()) {
					if (primaryKey.isKnownInternalPrimaryKey() && primaryKey.equals(key)) {
						return true;
					}
				}
			}
			return false;
		}

		/**
		 * Updates the caller's assigned keys after replacement mirrors receive their final keys.
		 *
		 * @param replacements keys of replacement mirrors before and after reconciliation
		 */
		void reassignReferenceKeys(@Nonnull Map<ReferenceKey, ReferenceKey> replacements) {
			if (this.assignedPrimaryKeys != null) {
				this.assignedPrimaryKeys.replaceAll((key, assigned) -> replacements.getOrDefault(assigned, assigned));
			}
			for (final Entry<ReferenceKey, ReferenceKey> replacement : replacements.entrySet()) {
				if (isScopeRetiredReference(replacement.getKey())) {
					if (this.assignedPrimaryKeys == null) {
						this.assignedPrimaryKeys = CollectionUtils.createHashMap(4);
					}
					this.assignedPrimaryKeys.put(
						new ComparableReferenceKey(replacement.getKey()), replacement.getValue()
					);
				}
			}
		}

		/**
		 * Checks if the given representative reference key (with representative attributes) was removed.
		 *
		 * @param representativeReferenceKey the representative reference key to check
		 * @return true if the representative reference was removed, false otherwise
		 */
		boolean isRepresentativeReferenceKeyRemoved(@Nonnull RepresentativeReferenceKey representativeReferenceKey) {
			return this.removedRepresentableReferenceKeys != null &&
			       this.removedRepresentableReferenceKeys.contains(representativeReferenceKey);
		}

		/**
		 * Registers a reference as removed, storing both its key and representative attribute values.
		 * Lazily allocates removal tracking sets if not already present.
		 *
		 * @param referenceKey the key of the removed reference
		 * @param representativeAttributeValues the representative attribute values of the removed reference
		 */
		void registerRemovedReference(
			@Nonnull ReferenceKey referenceKey,
			@Nonnull Serializable[] representativeAttributeValues
		) {
			if (this.removedRepresentableReferenceKeys == null) {
				this.removedRepresentableReferenceKeys = CollectionUtils.createHashSet(8);
			}
			this.removedRepresentableReferenceKeys.add(
				new RepresentativeReferenceKey(referenceKey, representativeAttributeValues)
			);

			if (this.removedReferenceKeys == null) {
				this.removedReferenceKeys = CollectionUtils.createHashSet(8);
			}
			Assert.isPremiseValid(
				referenceKey.isKnownInternalPrimaryKey(),
				"Removed reference key " + referenceKey + " must have known internal primary key!"
			);
			this.removedReferenceKeys.add(referenceKey);
		}

		/**
		 * Translates a comparable reference key to its assigned reference key with internal PK.
		 * If no assignment exists, validates that the original key has a known internal PK.
		 *
		 * @param comparableKey the comparable reference key to translate
		 * @return the assigned reference key, or the original key if no assignment exists
		 * @throws AssertionError if the key has no assignment and no known internal PK
		 */
		@Nonnull
		ReferenceKey translateToAssignedReferenceKey(@Nonnull ComparableReferenceKey comparableKey) {
			if (this.assignedPrimaryKeys == null) {
				Assert.isPremiseValid(
					comparableKey.referenceKey().isKnownInternalPrimaryKey(),
					"Reference key " + comparableKey + " has not been assigned a primary key!"
				);
				return comparableKey.referenceKey();
			}

			final ReferenceKey reassignedKey = this.assignedPrimaryKeys.get(comparableKey);
			if (reassignedKey == null) {
				Assert.isPremiseValid(
					comparableKey.referenceKey().isKnownInternalPrimaryKey(),
					"Reference key " + comparableKey + " has not been assigned a primary key!"
				);
				return comparableKey.referenceKey();
			}
			return reassignedKey;
		}

		/**
		 * Gets the assigned reference key for a given reference key, looking up via comparable key wrapper.
		 * Returns the input key if no assignment is found.
		 *
		 * @param referenceKey the reference key to look up
		 * @return the assigned reference key, or the input key if no assignment exists
		 */
		@Nonnull
		ReferenceKey getAssignedReferenceKey(@Nonnull ReferenceKey referenceKey) {
			if (this.assignedPrimaryKeys == null) {
				return referenceKey;
			}
			return ofNullable(this.assignedPrimaryKeys.get(new ComparableReferenceKey(referenceKey)))
				.orElse(referenceKey);
		}

		/**
		 * Returns the map of assigned primary keys.
		 *
		 * @return unmodifiable map of assigned keys, or empty map if no assignments exist
		 */
		@Nonnull
		Map<ComparableReferenceKey, ReferenceKey> getAssignedPrimaryKeys() {
			return this.assignedPrimaryKeys == null ?
				Collections.emptyMap() : this.assignedPrimaryKeys;
		}
	}

	/**
	 * A read-only accessor of an entity of the executor's own type that the root mutation does not mutate - see
	 * {@link ContainerizedLocalMutationExecutor#getAccessorOfOtherEntity(int)}. Every read goes through the executor,
	 * whose branches for other entities than its own ask the {@link InFlightEntityAccessorLookup} first and otherwise
	 * answer from the parts the root mutation has read of the entity already, reading the data store only for a part
	 * it has not (see {@link ForeignEntityStorageParts}). The entity has no pending locale change, no price identifier assigned in
	 * the root mutation and is not being removed, and nothing may change it through this accessor.
	 */
	private static final class OtherEntityAccessor implements WritableEntityStorageContainerAccessor {
		/**
		 * The executor every read goes through.
		 */
		@Nonnull private final ContainerizedLocalMutationExecutor executor;

		/**
		 * Creates the accessor.
		 *
		 * @param executor the executor every read goes through
		 */
		OtherEntityAccessor(@Nonnull ContainerizedLocalMutationExecutor executor) {
			this.executor = executor;
		}

		@Nonnull
		@Override
		public EntityBodyStoragePart getEntityStoragePart(
			@Nonnull String entityType,
			int entityPrimaryKey,
			@Nonnull EntityExistence expects
		) {
			return this.executor.getEntityStoragePart(entityType, entityPrimaryKey, expects);
		}

		@Nonnull
		@Override
		public AttributesStoragePart getAttributeStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
			return this.executor.getAttributeStoragePart(entityType, entityPrimaryKey);
		}

		@Nonnull
		@Override
		public AttributesStoragePart getAttributeStoragePart(
			@Nonnull String entityType,
			int entityPrimaryKey,
			@Nonnull Locale locale
		) {
			return this.executor.getAttributeStoragePart(entityType, entityPrimaryKey, locale);
		}

		@Nonnull
		@Override
		public AssociatedDataStoragePart getAssociatedDataStoragePart(
			@Nonnull String entityType,
			int entityPrimaryKey,
			@Nonnull AssociatedDataKey key
		) {
			return this.executor.getAssociatedDataStoragePart(entityType, entityPrimaryKey, key);
		}

		@Nonnull
		@Override
		public ReferencesStoragePart getReferencesStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
			return this.executor.getReferencesStoragePart(entityType, entityPrimaryKey);
		}

		@Nonnull
		@Override
		public PricesStoragePart getPriceStoragePart(@Nonnull String entityType, int entityPrimaryKey) {
			return this.executor.getPriceStoragePart(entityType, entityPrimaryKey);
		}

		@Override
		public boolean isEntityRemovedEntirely() {
			return false;
		}

		@Override
		public void registerAssignedPriceId(int entityPrimaryKey, @Nonnull PriceKey priceKey, int internalPriceId) {
			throw new GenericEvitaInternalError(
				"No price identifier may be assigned to entity " + entityPrimaryKey + " through the accessor of an " +
					"entity the root mutation does not mutate!"
			);
		}

		@Nonnull
		@Override
		public OptionalInt findExistingInternalId(
			@Nonnull String entityType,
			int entityPrimaryKey,
			@Nonnull PriceKey priceKey
		) {
			return getPriceStoragePart(entityType, entityPrimaryKey).findExistingInternalIds(priceKey);
		}

		@Nonnull
		@Override
		public LocaleWithScope[] getAddedLocales() {
			return EMPTY_LOCALE_WITH_SCOPES;
		}

		@Nonnull
		@Override
		public LocaleWithScope[] getRemovedLocales() {
			return EMPTY_LOCALE_WITH_SCOPES;
		}

		@Override
		public int getLocalesIdentityHash() {
			// the locales of an entity the root mutation does not mutate never change while it runs
			return 0;
		}

		@Nonnull
		@Override
		public WritableEntityStorageContainerAccessor getAccessorOfOtherEntity(int entityPrimaryKey) {
			return this.executor.getAccessorOfOtherEntity(entityPrimaryKey);
		}

		@Override
		public boolean isOtherEntityInFlight(int entityPrimaryKey) {
			return this.executor.isOtherEntityInFlight(entityPrimaryKey);
		}
	}

}
