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

package io.evitadb.spi.store.catalog.persistence;

import io.evitadb.api.CatalogVersionPin;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.EntityTypeAlreadyPresentInCatalogSchemaException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.TimeFlow;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.task.ServerTask;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.buffer.TrappedChanges;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaIOException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.InvalidClassifierFormatException;
import io.evitadb.function.BiIntConsumer;
import io.evitadb.index.CatalogIndex;
import io.evitadb.spi.store.catalog.header.HeaderInfoSupplier;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.header.model.CollectionReference;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.spi.store.catalog.shared.model.LogRecordReference;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.StringUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Top-level persistence service for a single evitaDB catalog. It is the primary entry point through which the
 * {@link CatalogContract} engine layer interacts with the underlying durable storage.
 *
 * Responsibilities of this interface include:
 * - Reading and writing the {@link io.evitadb.spi.store.catalog.header.model.CatalogHeader} (the root metadata record)
 * - Managing the catalog-level offset-index file (via {@link #getStoragePartPersistenceService(long)})
 * - Creating and providing access to per-collection {@link EntityCollectionPersistenceService} instances
 * - Appending to and reading from the Write-Ahead-Log (WAL) via {@link #appendWalAndDiscardDeferringSync} and the
 *   mutation streams
 * - Creating backups, restoring from backups, and duplicating catalogs
 * - Reporting catalog version history and point-in-time queries
 *
 * Lifecycle: an instance is created by {@link CatalogPersistenceServiceFactory} (loaded via `ServiceLoader`) and
 * lives as long as the catalog is open. It must be closed with {@link #close()} when the catalog shuts down.
 * Removing the files themselves is not this service's job: the folder a catalog occupies is owned by the engine
 * and is wiped through the folder context once the engine state no longer references it.
 *
 * The interface is parameterized to allow the storage-module implementation to use its own concrete types for
 * WAL file references, collection file references, and entity collection headers without exposing those types
 * to the engine module.
 *
 * @param <S> the concrete {@link LogRecordReference} type that identifies WAL file locations
 * @param <T> the concrete {@link CollectionReference} type that describes entity collection file locations in the
 *            catalog header
 * @param <U> the concrete {@link EntityCollectionHeader} type that carries per-collection metadata
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public non-sealed interface CatalogPersistenceService<S extends LogRecordReference, T extends CollectionReference, U extends EntityCollectionHeader> extends RichPersistenceService {
	/**
	 * This constant represents the current version of the storage protocol. The version is changed everytime
	 * the storage protocol on disk changes and the data with the old protocol version cannot be read by the new
	 * protocol version.
	 *
	 * This means that the data needs to be converted from old to new protocol version first.
	 */
	String CATALOG_FILE_SUFFIX = ".catalog";

	/**
	 * File suffix for entity collection data files. Each entity collection is stored in its own file whose name
	 * contains the camel-cased entity type name, the numeric entity type primary key, and a file rotation index,
	 * e.g. `Product-1_0.collection`. The rotation index allows multiple generations of the file to coexist on disk
	 * during compaction or snapshot operations.
	 */
	String ENTITY_COLLECTION_FILE_SUFFIX = ".collection";

	/**
	 * Marker file suffix written into a catalog directory when that catalog has been restored from a backup. The
	 * presence of this file signals that the catalog data must be replayed through the WAL before it can be used,
	 * since the backup may not include the most recent transactions.
	 */
	String RESTORE_FLAG = ".restored";

	/**
	 * Marker file written into a catalog directory the instant it is created, and removed **before** the engine
	 * state commits the binding that points at it. Its presence on an unreferenced folder therefore means an
	 * operation that was materialising that folder died part-way through, and the folder holds no data anyone
	 * can still reach — it is the only positive evidence that lets boot-time cleanup delete something.
	 *
	 * This is the opposite polarity to {@link #RESTORE_FLAG}: `.restored` says *"complete, adapt the name on
	 * load"*, `.provisional` says *"incomplete, do not trust"*. Both are needed; they answer different questions.
	 */
	String PROVISIONAL_FLAG = ".provisional";

	/**
	 * Marker file holding the name of the catalog whose data a folder carries. Written whenever the binding
	 * changes, so a folder that outlived a rename still says which catalog it belongs to — folder names are
	 * cosmetic and are only brought back in line at the next boot, while the server is not running.
	 *
	 * It exists for the operator doing disaster recovery against a bare storage directory with no server to
	 * ask; nothing in the engine reads it to make a decision, because the engine state is the sole authority
	 * on where a catalog lives.
	 */
	String CATALOG_NAME_FLAG = ".catalogname";

	/**
	 * Pre-compiled regex pattern that matches any entity collection file name and extracts the entity type primary
	 * key (group 1) and the file rotation index (group 2) from the name. Used for bulk discovery of all collection
	 * files in a catalog directory without knowing the entity types in advance.
	 */
	Pattern GENERIC_ENTITY_COLLECTION_PATTERN = Pattern.compile(".*-(\\d+)_(\\d+)" + ENTITY_COLLECTION_FILE_SUFFIX);

	/**
	 * Returns name of the bootstrap file that contains lead information to fetching the catalog header in fixed record
	 * size format. This file can be traversed by jumping on expected offsets.
	 *
	 * The argument is the *storage prefix* the folder's files are named with, which historically equalled the catalog
	 * name but no longer has to — see `DefaultCatalogPersistenceService#discoverStoragePrefix`.
	 *
	 * @param storagePrefix prefix shared by all files in the catalog folder
	 * @return name of the bootstrap file
	 */
	@Nonnull
	static String getCatalogBootstrapFileName(@Nonnull String storagePrefix) {
		return storagePrefix + BOOT_FILE_SUFFIX;
	}

	/**
	 * Returns name of the catalog data file that contains catalog schema and catalog indexes.
	 *
	 * @param storagePrefix prefix shared by all files in the catalog folder
	 * @param fileIndex     rotation index of the data file
	 * @return name of the catalog data file
	 */
	@Nonnull
	static String getCatalogDataStoreFileName(@Nonnull String storagePrefix, int fileIndex) {
		return storagePrefix + '_' + fileIndex + CATALOG_FILE_SUFFIX;
	}

	/**
	 * Returns the pattern used to match the data store file names carrying the passed storage prefix.
	 *
	 * The prefix is quoted rather than interpolated raw. Catalog names legally contain `.`
	 * (`ClassifierUtils.SUPPORTED_FORMAT_PATTERN` allows `[\p{Alnum}_.\-~]`), which is a regex wildcard, so an
	 * unquoted prefix matches files belonging to a *different* prefix — `my.catalog` would also match
	 * `myXcatalog_1.catalog`. That was harmless only while a catalog owned its folder exclusively and the prefix was
	 * a validated catalog name; once the prefix is discovered from disk and a folder can hold files under both an old
	 * and a new prefix, an over-permissive pattern selects the wrong catalog's data files.
	 *
	 * The suffix is quoted for the same reason — `.catalog` begins with a regex wildcard, so unquoted it would also
	 * match a file name ending `Xcatalog`.
	 *
	 * @param storagePrefix prefix shared by all files in the catalog folder
	 * @return the pattern used to match the data store file names, capturing the rotation index as group 1
	 */
	@Nonnull
	static Pattern getCatalogDataStoreFileNamePattern(@Nonnull String storagePrefix) {
		return Pattern.compile(Pattern.quote(storagePrefix) + "_(\\d+)" + Pattern.quote(CATALOG_FILE_SUFFIX));
	}

	/**
	 * Returns the index extracted from the given catalog data store file name.
	 * This method uses character-by-character parsing similar to the WAL file name index extraction.
	 *
	 * @param fileName the name of the catalog data store file
	 * @return the index extracted from the catalog data store file name
	 */
	static int getIndexFromCatalogFileName(@Nonnull String fileName) {
		int endIndex = fileName.length() - CATALOG_FILE_SUFFIX.length();
		int startIndex = endIndex;
		while (startIndex > 0 && Character.isDigit(fileName.charAt(startIndex - 1))) {
			startIndex--;
		}

		if (startIndex >= endIndex) {
			throw new GenericEvitaInternalError(
				"Invalid catalog file name `" + fileName + "`! Cannot extract index from it!"
			);
		}

		return Integer.parseInt(fileName, startIndex, endIndex, 10);
	}

	/**
	 * Returns name of the entity collection data file that contains entity schema, entity indexes and entity bodies.
	 */
	@Nonnull
	static String getEntityCollectionDataStoreFileName(@Nonnull String entityType, int entityTypePrimaryKey, int fileIndex) {
		return StringUtils.toCamelCase(entityType) + '-' + entityTypePrimaryKey + '_' + fileIndex + ENTITY_COLLECTION_FILE_SUFFIX;
	}

	/**
	 * Returns the file name pattern for the entity collection data store file matching the given entity type.
	 *
	 * @param entityType the type of the entity
	 * @return the compiled pattern for the file name matching the entity collection data store file
	 */
	@Nonnull
	static Pattern getEntityCollectionDataStoreFileNamePattern(@Nonnull String entityType, int entityTypePrimaryKey) {
		return Pattern.compile(StringUtils.toCamelCase(entityType) + "-" + entityTypePrimaryKey + "_(\\d+)" + ENTITY_COLLECTION_FILE_SUFFIX);
	}

	/**
	 * Returns the index and entity type primary key extracted from the given entity collection data store file name.
	 *
	 * @param fileName the name of the entity collection data store file
	 * @return the index and entity type primary key extracted from the entity collection data store file name
	 */
	@Nonnull
	static EntityTypePrimaryKeyAndFileIndex getEntityPrimaryKeyAndIndexFromEntityCollectionFileName(@Nonnull String fileName) {
		final Matcher matcher = GENERIC_ENTITY_COLLECTION_PATTERN.matcher(fileName);
		if (matcher.matches()) {
			return new EntityTypePrimaryKeyAndFileIndex(
				Integer.parseInt(matcher.group(1)),
				Integer.parseInt(matcher.group(2))
			);
		} else {
			throw new GenericEvitaInternalError(
				"Entity collection file name does not match the expected pattern.",
				"Entity collection file name does not match the expected pattern: " + fileName
			);
		}
	}

	/**
	 * Returns name of the Write-Ahead-Log file that contains all mutations that were not yet propagated to the catalog
	 * data file.
	 *
	 * @param storagePrefix prefix shared by all files in the catalog folder
	 * @param fileIndex     index of the WAL file
	 * @return name of the WAL file
	 */
	@Nonnull
	static String getWalFileName(@Nonnull String storagePrefix, int fileIndex) {
		return storagePrefix + '_' + fileIndex + WAL_FILE_SUFFIX;
	}

	/**
	 * Method for internal use - allows emitting start events when observability facilities are already initialized.
	 * If we didn't postpone this initialization, events would become lost.
	 */
	void emitObservabilityEvents();

	/**
	 * Retrieves the {@link CatalogStoragePartPersistenceService} associated with this {@link CatalogPersistenceService}.
	 *
	 * @param catalogVersion the version of the catalog
	 * @return the {@link CatalogStoragePartPersistenceService} associated with this {@link CatalogPersistenceService}
	 */
	@Nonnull
	<W extends StorageDescriptor> CatalogStoragePartPersistenceService<S, T, W> getStoragePartPersistenceService(long catalogVersion);

	/**
	 * Returns the last catalog version that was **checkpointed** to the persistent storage.
	 *
	 * With a checkpoint interval configured this may lag {@link #getLastAppliedCatalogVersion()} - which answers the
	 * different question of what has been *written* - by up to that interval. That is the intended meaning: the
	 * answer this method gives is used to tell a failure that struck before durability from one that struck after,
	 * and a version that has not been checkpointed genuinely is not on disk - a restart resumes below it and replays
	 * the rest from the write-ahead log.
	 *
	 * @return the last catalog version whose checkpoint completed
	 */
	long getLastCatalogVersion();

	/**
	 * Returns the last catalog version whose header was written, whether or not it has been checkpointed.
	 *
	 * Answers "has anything been stored since?", which is a different question from
	 * {@link #getLastCatalogVersion()}'s "what is safely on the device?". Callers deciding whether a round has
	 * anything to write want this one, otherwise every round between two checkpoints looks like a change.
	 *
	 * @return the last catalog version handed to
	 *         {@link #storeHeader(UUID, CatalogState, long, int, TransactionMutation, List, DataStoreMemoryBuffer)}
	 */
	long getLastAppliedCatalogVersion();

	/**
	 * Returns {@link CatalogHeader} valid at `catalogVersion`. The header is initialized in the instance constructor
	 * and (because it's immutable) is exchanged with each
	 * {@link #storeHeader(UUID, CatalogState, long, int, TransactionMutation, List, DataStoreMemoryBuffer)} method call -
	 * but a request for a version older than the newest stored header answers the header of that older version, never
	 * the newest one. See {@link CatalogStoragePartPersistenceService#getCatalogHeader(long)} for the full contract.
	 *
	 * @param catalogVersion the version of the catalog the header must be valid at
	 * @return the header of the catalog valid at `catalogVersion`
	 */
	@Nonnull
	CatalogHeader<S, T> getCatalogHeader(long catalogVersion);

	/**
	 * Verifies if passed entity type name is valid and unique among other entity types after file name normalization.
	 *
	 * @throws EntityTypeAlreadyPresentInCatalogSchemaException when multiple entity types translate to same file name
	 * @throws InvalidClassifierFormatException                 when entity type contains invalid characters or reserved keywords
	 */
	void verifyEntityType(@Nonnull Collection<EntityCollection> existingEntityCollections, @Nonnull String entityType)
		throws EntityTypeAlreadyPresentInCatalogSchemaException, InvalidClassifierFormatException;

	/**
	 * Method reconstructs catalog index from underlying containers.
	 */
	@Nonnull
	Optional<CatalogIndex> readCatalogIndex(
		@Nonnull Catalog catalog,
		@Nonnull Scope scope
	);

	/**
	 * Serializes all {@link EntityCollection} of the catalog to the persistent storage.
	 *
	 * @param catalogId                      the id of the catalog which doesn't change with catalog rename
	 * @param catalogState                   the state of the catalog
	 * @param catalogVersion                 the version of the catalog
	 * @param lastEntityCollectionPrimaryKey the last primary key of the entity collection
	 * @param lastProcessedTransaction       the last processed transaction
	 * @param entityHeaders                  the list of entity collection headers
	 * @throws EvitaIOException              when writing to the persistent storage fails
	 */
	void storeHeader(
		@Nonnull UUID catalogId,
		@Nonnull CatalogState catalogState,
		long catalogVersion,
		int lastEntityCollectionPrimaryKey,
		@Nullable TransactionMutation lastProcessedTransaction,
		@Nonnull List<U> entityHeaders,
		@Nonnull DataStoreMemoryBuffer dataStoreBuffer
	) throws EvitaIOException;

	/**
	 * Method creates the service allowing access to the persisted contents of particular {@link EntityCollection}.
	 *
	 * @param catalogVersion       the version of the catalog
	 * @param entityType           the type of the entity
	 * @param entityTypePrimaryKey the primary key of the entity type
	 */
	@Nonnull
	<W extends StorageDescriptor> EntityCollectionPersistenceService<W, U> getOrCreateEntityCollectionPersistenceService(
		long catalogVersion,
		@Nonnull String entityType,
		int entityTypePrimaryKey
	);

	/**
	 * Flushes changes in transactional memory to the persistent storage including the transactional id key.
	 *
	 * @param catalogVersion         new catalog version
	 * @param headerInfoSupplier     provides wrapping entity collection information for the header
	 * @param entityCollectionHeader the header of the entity collection
	 */
	@Nonnull
	<W extends StorageDescriptor> Optional<EntityCollectionPersistenceService<W, U>> flush(
		long catalogVersion,
		@Nonnull HeaderInfoSupplier headerInfoSupplier,
		@Nonnull U entityCollectionHeader,
		@Nonnull DataStoreMemoryBuffer dataStoreBuffer
	);

	/**
	 * Method reads the header of the {@link EntityCollection} from the persistent storage.
	 *
	 * @param catalogVersion       version of the catalog
	 * @param entityTypePrimaryKey primary key of the entity type
	 * @return header of the entity collection
	 */
	@Nonnull
	U getEntityCollectionHeader(
		long catalogVersion,
		int entityTypePrimaryKey
	);

	/**
	 * Transitions the catalog to LIVE state.
	 *
	 * @param catalogVersion the version of the catalog to transition to LIVE state
	 */
	void goLive(long catalogVersion);

	/**
	 * Method updates {@link CatalogHeader} with the given entity collection headers. All other information in the catalog
	 * header remains unchanged.
	 *
	 * @param catalogVersion       version of the catalog
	 * @param entityCollectionHeaders the array of entity collection headers to update
	 */
	void updateEntityCollectionHeaders(
		long catalogVersion,
		@Nonnull EntityCollectionHeader[] entityCollectionHeaders
	);

	/**
	 * Method creates the service allowing to store and read Write-Ahead-Log entries. The catalog schema and
	 * entity schema accessor are threaded in so the WAL write path can resolve the effective, schema-declared
	 * conflict resolution per entity type — the conflict keys emitted per mutation depend on the
	 * per-catalog / per-entity / per-item conflict resolution declared in the schema, not just the engine
	 * default.
	 *
	 * @param transactionId        the unique identifier of the transaction the WAL service serves
	 * @param catalogSchema        the current catalog schema, source of the catalog-level conflict resolution
	 * @param entitySchemaAccessor accessor returning the entity schema for a given entity type, or null when
	 *                             the type has no schema yet (e.g. during creation with schema evolution)
	 */
	@Nonnull
	IsolatedWalPersistenceService createIsolatedWalPersistenceService(
		@Nonnull UUID transactionId,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull Function<String, EntitySchemaContract> entitySchemaAccessor
	);

	/**
	 * Appends the given transaction mutation to the write-ahead log (WAL) and appends its mutation chain taken from
	 * offHeapWithFileBackupReference. After that it discards the specified off-heap data with file backup reference.
	 *
	 * The transaction is **not** durable when this method returns - only written. The caller takes over the
	 * obligation to call {@link #syncWal()} and must not report the transaction as persisted to anyone
	 * (nor let it be checkpointed into the data files) until that force has completed.
	 *
	 * This is what allows one device sync to cover a whole batch of transactions instead of one each:
	 * the appending thread keeps writing while an earlier force is still in flight.
	 *
	 * @param catalogVersion      current version of the catalog
	 * @param transactionMutation The transaction mutation to append to the WAL.
	 * @param walReference        The off-heap data with file backup reference to discard.
	 * @return the number of Bytes written
	 */
	long appendWalAndDiscardDeferringSync(
		long catalogVersion,
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull LogRecordReference walReference
	);

	/**
	 * Makes everything appended to the WAL so far durable.
	 *
	 * Callers that intend to declare a particular catalog version durable must sample that version
	 * **before** calling this method - appends landing while the force is in flight may or may not be
	 * covered by it. A WAL that has never been written is a no-op.
	 */
	void syncWal();

	/**
	 * Retrieves the first non-processed transaction in the WAL.
	 *
	 * @param catalogVersion version of the catalog
	 * @return the first non-processed transaction in the WAL
	 */
	@Nonnull
	Optional<TransactionMutation> getFirstNonProcessedTransactionInWal(
		long catalogVersion
	);

	/**
	 * Relabels this catalog as `catalogNameToBeReplaced`, in place.
	 *
	 * The name is rewritten into the catalog's header and schema and a fresh bootstrap record is written — that
	 * is the whole of it. **Nothing is moved, copied or deleted**: the catalog keeps the folder it already
	 * occupies and every file inside keeps the name it already has. File names inside a folder are
	 * discovered from the folder's own bootstrap file rather than derived from the catalog name, which is what
	 * lets them stay put; the folder that the replaced catalog used to occupy is the caller's concern, retired
	 * through the engine state rather than deleted here.
	 *
	 * The returned service addresses the same folder under the new name; this one is closed.
	 *
	 * @param catalogVersion                    version of the catalog
	 * @param catalogNameToBeReplaced           name of the catalog to be replaced by this catalog
	 * @param catalogNameVariationsToBeReplaced variations of the catalog name to be replaced by this catalog
	 * @param catalogSchema                     the schema of the catalog
	 * @param progressObserver                  observer function accepting two integers - steps done and total steps
	 */
	@Nonnull
	CatalogPersistenceService<S, T, U> replaceWith(
		long catalogVersion,
		@Nonnull String catalogNameToBeReplaced,
		@Nonnull Map<NamingConvention, String> catalogNameVariationsToBeReplaced,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull DataStoreMemoryBuffer dataStoreMemoryBuffer,
		@Nonnull BiIntConsumer progressObserver
	);

	/**
	 * Copies the stored collection to its new name and retires the source storage after publication.
	 *
	 * @param catalogVersion version whose collection data is copied
	 * @param entityType collection name under which to find the stored source
	 * @param entityTypePrimaryKey primary key of the collection being copied
	 * @param newEntityType collection name the copy takes
	 * @return persistence service for the copy
	 */
	@Nonnull
	<W extends StorageDescriptor> EntityCollectionPersistenceService<W, U> replaceCollectionWith(
		long catalogVersion,
		@Nonnull String entityType,
		int entityTypePrimaryKey,
		@Nonnull String newEntityType
	);

	/**
	 * Copies a flushed collection to its new name using the generation named by its flush result.
	 *
	 * @param catalogVersion version whose collection data is copied
	 * @param sourceHeader header of the stored source, including any compaction since publication
	 * @param newEntityType collection name the copy takes
	 * @return persistence service for the copy
	 */
	@Nonnull
	<W extends StorageDescriptor> EntityCollectionPersistenceService<W, U> replaceCollectionWith(
		long catalogVersion,
		@Nonnull U sourceHeader,
		@Nonnull String newEntityType
	);

	/**
	 * Method deletes entity collection persistent storage and removes collection from the schema.
	 *
	 * @param catalogVersion         version of the catalog in which the collection should be considered removed
	 * @param entityCollectionHeader entity collection header
	 */
	void deleteEntityCollection(
		long catalogVersion,
		@Nonnull U entityCollectionHeader
	);

	/**
	 * Retrieves a stream of committed mutations starting with a {@link TransactionMutation} that will transition
	 * the catalog to the given version. The stream goes through all the mutations in this transaction and continues
	 * forward with next transaction after that until the end of the WAL.
	 *
	 * DO NOT USE THIS METHOD if the WAL is being actively written to. Use {@link #getCommittedLiveMutationStream(long, long, VersionSource)}
	 *
	 * @param catalogVersion version of the catalog to start the stream with
	 * @return a stream containing committed mutations
	 */
	@Nonnull
	Stream<CatalogBoundMutation> getCommittedMutationStream(long catalogVersion);

	/**
	 * Retrieves a stream of committed mutations starting with a {@link TransactionMutation} that will transition
	 * the catalog to the given version. The stream goes through all the mutations in this transaction from last to
	 * first one and continues backward with previous transaction after that until the beginning of the WAL.
	 *
	 * @param catalogVersion version of the catalog to start the stream with, if null is provided then the stream will
	 *                       start with the last transaction in the WAL
	 * @return a stream containing committed mutations
	 */
	@Nonnull
	Stream<CatalogBoundMutation> getReversedCommittedMutationStream(@Nullable Long catalogVersion);

	/**
	 * Retrieves a stream of committed mutations starting with a {@link TransactionMutation} that will transition
	 * the catalog to the given version. This method differs from {@link #getCommittedMutationStream(long)} in that
	 * it expects the WAL is being actively written to and the returned stream may be potentially infinite.
	 *
	 * @param startCatalogVersion     the catalog version to start reading from
	 * @param requestedCatalogVersion the minimal catalog version to finish reading
	 * @return a stream containing committed mutations
	 */
	@Nonnull
	Stream<CatalogBoundMutation> getCommittedLiveMutationStream(
		long startCatalogVersion, long requestedCatalogVersion, @Nonnull VersionSource versionSource
	);

	/**
	 * Retrieves the last catalog version written in the WAL stream.
	 *
	 * @return the last catalog version written in the WAL stream
	 */
	long getLastCatalogVersionInMutationStream();

	/**
	 * Retrieves the first catalog version present in the current WAL file segment. This is the lowest catalog version
	 * that can still be replayed from the live WAL without consulting rotated-out or purged WAL files. Primarily used
	 * for diagnostic / observability purposes - tells operators the lower bound of the replay window reachable from
	 * the current WAL file.
	 *
	 * @return the first catalog version in the current WAL file, or `-1` if the current WAL file is empty
	 */
	long getFirstCatalogVersionInMutationStream();

	/**
	 * Retrieves the first catalog version the WAL can still replay once retention has removed older WAL files -
	 * the version a reader positioned below it can no longer be served from. Unlike
	 * {@link #getFirstCatalogVersionInMutationStream()} it looks at the oldest surviving WAL file, not the current
	 * one.
	 *
	 * A WAL that has never lost a file answers `-1` even when its first transaction starts above version one: the
	 * versions below it were never transactions (they belong to the warm-up phase), so nothing was removed and a
	 * reader starting below them misses nothing.
	 *
	 * @return the first replayable catalog version, or `-1` when retention has not removed any WAL file
	 */
	long getFirstReplayableCatalogVersion();

	/**
	 * We need to forget all volatile data when the data written to catalog aren't going to be committed (incorporated
	 * in the final state). Usually the data written by {@link #getStoragePartPersistenceService(long)}  are immediately
	 * written to the disk and are volatile until {@link #storeHeader(UUID, CatalogState, long, int, TransactionMutation, List, DataStoreMemoryBuffer)}
	 * is called. But those data can be read within particular transaction from the volatile storage and we need to
	 * forget them when the transaction is rolled back.
	 */
	void forgetVolatileData();

	/**
	 * Returns a paginated list of catalog versions based on the provided time flow, page number, and page size.
	 * It returns only versions that are known in history - there may be a lot of other versions for which we don't have
	 * information anymore, because the data were purged to save space.
	 *
	 * @param timeFlow the time flow used to filter the catalog versions
	 * @param page     the page number of the paginated list
	 * @param pageSize the number of versions per page
	 * @return a paginated list of {@link MaterializedVersionBlock} instances
	 */
	@Nonnull
	PaginatedList<MaterializedVersionBlock> getCatalogVersions(@Nonnull TimeFlow timeFlow, int page, int pageSize);

	/**
	 * Returns information about the version that was valid at the specified moment in time. If the moment is not
	 * specified method returns the first version known to the catalog mutation history.
	 *
	 * @param moment the moment in time for which the catalog version should be returned
	 * @return the catalog version that was valid at the specified moment, or the first version known to the catalog
	 * mutation history if no moment was specified
	 * @throws TemporalDataNotAvailableException when data for the particular moment is not available anymore
	 */
	@Nonnull
	MaterializedVersionBlock getFirstCatalogVersionAfter(@Nullable OffsetDateTime moment) throws TemporalDataNotAvailableException;

	/**
	 * Returns information about the last version that was valid before the specified moment in time. If the moment is
	 * not specified method returns the first version known to the catalog mutation history.
	 *
	 * @param moment the moment in time for which the last catalog version should be returned
	 * @return the catalog version that was valid at the specified moment, or the first version known to the catalog
	 * mutation history if no moment was specified
	 * @throws TemporalDataNotAvailableException when data for the particular moment is not available anymore
	 */
	MaterializedVersionBlock getLastCatalogVersionBefore(@Nullable OffsetDateTime moment) throws TemporalDataNotAvailableException;

	/**
	 * Returns a list of {@link WriteAheadLogVersionDescriptor} instances for the given catalog versions. A version
	 * not known in history - because it was purged or never committed - is omitted from the result rather than
	 * represented by a placeholder, so the result can be shorter than `catalogVersion` and does not align with it
	 * positionally. An empty list is returned when no history is available at all. Correlate each returned
	 * descriptor with the request by its own {@link WriteAheadLogVersionDescriptor#version()}, never by index.
	 * Creating a descriptor could be an expensive operation, so it's recommended to request only as many
	 * versions at once as the client actually needs, rather than materializing a large list up front.
	 *
	 * @param catalogVersion the catalog versions to get descriptors for
	 * @return descriptors for those requested versions still known to history; may be shorter than `catalogVersion`
	 */
	@Nonnull
	List<WriteAheadLogVersionDescriptor> getCatalogVersionDescriptors(long... catalogVersion);

	/**
	 * Method deletes all files in catalog folder which are not mentioned in the catalog header of currently used
	 * bootstrap record.
	 */
	void purgeAllObsoleteFiles();

	/**
	 * Creates a backup of the specified catalog and returns an InputStream to read the binary data of the zip file.
	 *
	 * @param pastMoment     leave null for creating backup for actual dataset, or specify past moment to create backup for
	 *                       the dataset as it was at that moment
	 * @param catalogVersion precise catalog version to create backup for, or null to create backup for the latest version,
	 *                       when set not null, the pastMoment parameter is ignored
	 * @param includingWAL   if true, the backup will include the Write-Ahead Log (WAL) file and when the catalog is
	 *                       restored, it'll replay the WAL contents locally to bring the catalog to the current state
	 * @param onStart        callback that is called before the backup starts
	 * @return path to the file where the backup was created
	 * @throws TemporalDataNotAvailableException when the past data is not available
	 */
	@Nonnull
	ServerTask<?, FileForFetch> createBackupTask(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException;

	/**
	 * Creates a full backup of the specified catalog and returns an InputStream to read the binary data of the zip file.
	 *
	 * @param onStart        callback that is called before the backup starts
	 * @return path to the file where the backup was created
	 */
	@Nonnull
	ServerTask<?, FileForFetch> createFullBackupTask(
		@Nullable LongFunction<CatalogVersionPin> onStart
	);

	/**
	 * Duplicates an existing catalog to create a new catalog with a different name.
	 *
	 * The folder the copy lands in is passed in rather than derived from the target name: which directory a
	 * catalog occupies is engine state, and the duplicate is one of the three paths that materialise a folder.
	 * The caller allocates it, marks it provisional, and clears that marker once this future completes.
	 *
	 * @param targetCatalogName name of the target catalog to be created
	 * @param targetFolderId    folder the copy is written into, already allocated by the caller
	 * @param storageOptions storage configuration options
	 * @return progressing future that tracks the duplication process
	 *
	 * @throws EvitaIOException when an I/O error occurs during the duplication process
	 */
	@Nonnull
	ProgressingFuture<Void> duplicateCatalog(
		@Nonnull String targetCatalogName,
		@Nonnull CatalogFolderId targetFolderId,
		@Nonnull StorageOptions storageOptions
	) throws EvitaIOException;

	/**
	 * Performs a structural integrity check of the catalog's persistent storage. The check validates that every
	 * entity collection file referenced by the catalog header is readable, that the internal offset index is
	 * consistent (no overlapping or missing records), and that checksums embedded in storage records match their
	 * actual content.
	 *
	 * An exception is thrown if any integrity violation is detected. The method is intended for offline diagnostics
	 * and should not be called while the catalog is actively accepting write transactions.
	 */
	void verifyIntegrity();

	/**
	 * Measures the catalog's disk footprint and attributes it to the storage classes that have different remedies -
	 * live data, compaction waste, retained write-ahead log, files awaiting deletion and the bootstrap file. The
	 * measured total is {@link CatalogStorageFootprint#totalBytes()}; it is the sum of a single flat listing of the
	 * catalog directory rather than a recursive walk.
	 *
	 * This replaced a plain size-on-disk scalar, which had no caller left once the statistics path stopped needing
	 * it. Reintroduce one only if something genuinely wants the total without the breakdown - the breakdown costs
	 * one listing plus a counter read per open data store, so the scalar was never the cheaper answer.
	 *
	 * @return the decomposed footprint of this catalog
	 */
	@Nonnull
	CatalogStorageFootprint measureStorageFootprint();

	/**
	 * Breaks the catalog's **own** data store down by storage-part type - the file holding the catalog schema, the
	 * headers and the catalog-level indexes. Entity collections keep their records - their entity schema included - in
	 * their own data stores and answer for themselves through
	 * {@link EntityCollectionPersistenceService#measureStoragePartComposition()}; there is deliberately no
	 * catalog-wide sum, because adding records of different types out of different data stores yields a number with
	 * no operational meaning.
	 *
	 * The breakdown is an in-memory map read - the per-type counts and bytes are maintained as the flush is promoted,
	 * never recomputed by walking the file.
	 *
	 * @return the per-type breakdown, ordered by {@link StoragePartFootprint#LARGEST_FIRST}
	 */
	@Nonnull
	StoragePartFootprint[] measureStoragePartComposition();

	/**
	 * Reports what the catalog's **own** data store is holding in memory rather than on disk - the records written but
	 * not yet flushed, and the multi-version history it cannot release while an old session is still reading it.
	 *
	 * Scoped to this one data store, like {@link #measureStoragePartComposition()} and unlike
	 * {@link #measureStorageFootprint()}. A catalog-wide figure is the sum of this and every collection's
	 * {@link EntityCollectionPersistenceService#measureVolatileData()}; unlike the storage-part breakdown that sum is
	 * meaningful, because bytes held in memory add up across stores no matter what they hold.
	 *
	 * Every value is a counter read; nothing is walked and no file is touched.
	 *
	 * @return what this data store holds that is not on disk
	 */
	@Nonnull
	VolatileDataFootprint measureVolatileData();

	/**
	 * Measures everything the fragmentation report needs: how the catalog directory's bytes classify, whether any of
	 * its data stores is due for compaction, and when the next one will be - the latter two both for the catalog's
	 * own store alone and folded across every collection store it currently holds open.
	 *
	 * Unlike {@link #measureStoragePartComposition()} the fold **is** meaningful here, for the same reason
	 * {@link #measureVolatileData()} may be summed by its caller: eligibility is a disjunction and a rate of stranded
	 * bytes adds up regardless of which store stranded them. A collection whose persistence service this catalog does
	 * not hold open is absent from the sum rather than guessed at - the same rule
	 * {@link #measureStorageFootprint()} applies to a file whose live size no open index can report.
	 *
	 * **This returns the footprint too, rather than leaving the caller to fetch it**, because the predicate is
	 * evaluated against the very file lengths the footprint classifies - see {@link CatalogFragmentationSnapshot} for
	 * why they have to come from one listing. A caller that wants only the byte classification calls
	 * {@link #measureStorageFootprint()} and pays for no forecast at all.
	 *
	 * The predicate is evaluated here rather than by the caller so that it cannot drift from the trigger that
	 * actually fires compaction - see {@link CompactionForecast}.
	 *
	 * @return the footprint and the compaction forecast, measured together
	 */
	@Nonnull
	CatalogFragmentationSnapshot measureFragmentation();

	/**
	 * Describes how this catalog's deferred-checkpoint fence is behaving - what the last completed checkpoint cost and
	 * how far behind the physical device the catalog is allowed to run.
	 *
	 * Free of file-system access: every figure is an in-memory read of state the checkpoint path already maintains.
	 *
	 * @return the durability snapshot, or `null` when this catalog checkpoints at the end of every round and there is
	 * therefore no fence to describe - either because no checkpoint interval is configured or because writes are not
	 * synced to the device at all
	 */
	@Nullable
	DurabilitySnapshot measureDurability();

	/**
	 * Method closes this persistence service and also all {@link EntityCollectionPersistenceService} that were created
	 * via. {@link #getOrCreateEntityCollectionPersistenceService(long, String, int)}.
	 *
	 * You need to call {@link #storeHeader(UUID, CatalogState, long, int, TransactionMutation, List, DataStoreMemoryBuffer)}
	 * or {@link #flushTrappedUpdates(long, TrappedChanges, IntConsumer)}  before this method is called, or you will lose your
	 * data in memory buffers.
	 */
	@Override
	void close();

	/**
	 * Tuple for returning multiple values from {@link #getEntityPrimaryKeyAndIndexFromEntityCollectionFileName} method.
	 *
	 * @param entityTypePrimaryKey the primary key of the entity type
	 * @param fileIndex            the index of the file
	 */
	record EntityTypePrimaryKeyAndFileIndex(
		int entityTypePrimaryKey,
		int fileIndex
	) {
	}

}
