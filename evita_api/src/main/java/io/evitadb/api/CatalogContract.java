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

package io.evitadb.api;

import io.evitadb.api.exception.CatalogNotAliveException;
import io.evitadb.api.exception.ChangeCaptureResumePositionInvalidException;
import io.evitadb.api.exception.IndexNotFoundException;
import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.TimeFlow;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
// shadows the legacy same-package `io.evitadb.api.CatalogStatistics`, which survives only to feed the deprecated
// instance-wide RPC and is not what this contract speaks in any more
import io.evitadb.api.statistics.BrowsedIndex;
import io.evitadb.api.statistics.CatalogStatistics;
import io.evitadb.api.statistics.CatalogStatisticsComponent;
import io.evitadb.api.statistics.IndexBrowseCriteria;
import io.evitadb.api.statistics.IndexBrowseResult;
import io.evitadb.api.statistics.IndexDetail;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.task.ServerTask;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.EvitaInvalidUsageException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.stream.Stream;

/**
 * Catalog is a fragment of evitaDB database that can be compared to a schema of relational database. Catalog allows
 * handling multiple isolated data collections inside single evitaDB instance. Catalogs in evitaDB are isolated one from
 * another and share no single thing. They have separate {@link CatalogSchemaContract}, separate data and cannot share
 * {@link EvitaSessionContract}. It means that EvitaSession is bound to its catalog since creation and cannot query
 * different catalog than this one.
 *
 * Catalog is an abstraction for "database" in the sense of relational databases. Catalog contains all entities and data
 * connected with single client. In the e-commerce world catalog means "single e-shop" although it may not be the truth
 * in every case. Catalog manages set of {@link EntityCollectionContract} uniquely identified by their
 * {@link EntityCollectionContract#getEntityType()}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public interface CatalogContract {

	/**
	 * Returns unique catalog id that doesn't change with catalog schema changes - such as renaming.
	 * The id is assigned to the catalog when it is created and never changes.
	 *
	 * @return unique catalog id
	 */
	@Nonnull
	UUID getCatalogId();

	/**
	 * Returns read-only catalog configuration.
	 */
	@Nonnull
	SealedCatalogSchema getSchema();

	/**
	 * Updates the internal schema based on the provided schema mutations. This method processes a series of
	 * {@link LocalCatalogSchemaMutation} objects to modify the current catalog schema, handling different types
	 * of schema mutations including entity schema creation, removal, modification, and renaming. It registers
	 * mutations with an active transaction if available, applies schema modifications, and ensures persistence.
	 *
	 * A failure restores the catalog schema but cannot undo changes already applied to entity collections. Once the
	 * call has started registering its mutations with the active transaction, a failure therefore marks that
	 * transaction rollback-only with the failure as its cause, so none of its changes are committed. A refusal raised
	 * before the first registration, such as the up-front check of the whole batch, leaves the transaction untouched.
	 *
	 * The entity schema changes a catalog mutation cascades into - such as the removal of a global attribute from every
	 * entity schema using it - are applied right after that mutation, before the mutations that follow it, the way the
	 * replay of the WAL applies them.
	 *
	 * @param sessionId an optional session ID that can be used to register the mutations with an active session
	 * @param schemaMutation an array of {@link LocalCatalogSchemaMutation} objects that specify the mutations
	 *                       to apply to the catalog schema
	 * @return the updated {@link SealedCatalogSchema} reflecting all applied mutations
	 */
	@Nonnull
	SealedCatalogSchema updateSchema(
		@Nonnull EvitaContract evita,
		@Nullable UUID sessionId,
		@Nonnull LocalCatalogSchemaMutation... schemaMutation
	) throws SchemaAlteringException;

	/**
	 * Returns state of this catalog instance.
	 */
	@Nonnull
	CatalogState getCatalogState();

	/**
	 * Returns name of the Catalog instance. Name must be unique across all catalogs inside same {@link EvitaContract}
	 * instance. Name of the catalog must be equal to {@link CatalogSchemaContract#getName()}.
	 */
	@Nonnull
	String getName();

	/**
	 * Returns catalog header version that is incremented with each update. Version is not stored on the disk,
	 * it serves only to distinguish whether there is any change made in the header and whether it needs to be persisted
	 * on disk.
	 */
	long getVersion();

	/**
	 * Returns true if catalog supports transaction.
	 */
	boolean supportsTransaction();

	/**
	 * Returns set of all maintained {@link EntityCollectionContract} - i.e. entity types.
	 */
	@Nonnull
	Set<String> getEntityTypes();

	/**
	 * Method returns a response containing entities that match passed `evitaRequest`. This is universal method for
	 * accessing multiple entities from the collection in a paginated fashion in requested form of completeness.
	 *
	 * The method is used to locate entities of up-front unknown type by their globally unique attributes.
	 */
	@Nonnull
	<S extends Serializable, T extends EvitaResponse<S>> T getEntities(@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session);

	/**
	 * Applies mutation to the catalog. This is a generic method that accepts any mutation and tries to apply it to
	 * the catalog. If the mutation is not applicable to the catalog, exception is thrown.
	 *
	 * @param session  session that is applying the mutation
	 * @param mutation mutation to be applied
	 * @throws InvalidMutationException when mutation is not applicable to the catalog
	 */
	void applyMutation(@Nonnull EvitaSessionContract session, @Nonnull CatalogBoundMutation mutation) throws InvalidMutationException;

	/**
	 * Returns collection maintaining all entities of same type.
	 *
	 * @param entityType type (name) of the entity
	 */
	@Nonnull
	Optional<EntityCollectionContract> getCollectionForEntity(@Nonnull String entityType);

	/**
	 * Returns collection maintaining all entities of same type or throws standardized exception.
	 *
	 * @param entityType type (name) of the entity
	 */
	@Nonnull
	EntityCollectionContract getCollectionForEntityOrThrowException(@Nonnull String entityType) throws CollectionNotFoundException;

	/**
	 * Returns collection maintaining all entities of same type or throws standardized exception.
	 *
	 * @param entityTypePrimaryKey primary key of the entity collection - see {@link EntityCollectionContract#getEntityTypePrimaryKey()}
	 */
	@Nonnull
	EntityCollectionContract getCollectionForEntityPrimaryKeyOrThrowException(int entityTypePrimaryKey) throws CollectionNotFoundException;

	/**
	 * Returns collection maintaining all entities of same type. If no such collection exists new one is created.
	 *
	 * @param entityType type (name) of the entity
	 * @throws SchemaAlteringException when collection doesn't exist and {@link CatalogSchemaContract#getCatalogEvolutionMode()}
	 *                                 doesn't allow {@link CatalogEvolutionMode#ADDING_ENTITY_TYPES}
	 */
	@Nonnull
	EntityCollectionContract getOrCreateCollectionForEntity(@Nonnull EvitaSessionContract session, @Nonnull String entityType)
		throws SchemaAlteringException;

	/**
	 * Relabels this catalog as `updatedSchema.getName()`, so that it becomes the catalog known under that name.
	 *
	 * **No folder is replaced and nothing is copied or moved.** The catalog keeps the storage folder it already
	 * occupies; the operation rewrites the name held in that folder's header and schema and hands back a catalog
	 * instance addressing the same data under the new name. Retiring the folder the replaced catalog used
	 * to occupy is the caller's concern — it is tombstoned through the engine state, not deleted here.
	 *
	 * @param updatedSchema        schema carrying the name this catalog is to be known under
	 * @param catalogToBeReplaced  catalog being superseded, or `null` when this is a rename onto a free name
	 * @return future producing the catalog instance serving the new name
	 */
	@Nonnull
	ProgressingFuture<CatalogContract> replace(
		@Nonnull CatalogSchemaContract updatedSchema,
		@Nullable CatalogContract catalogToBeReplaced
	);

	/**
	 * Returns map with current {@link EntitySchemaContract entity schema} instances indexed by their
	 * {@link EntitySchemaContract#getName() name}.
	 *
	 * @return map with current {@link EntitySchemaContract entity schema} instances indexed by their name
	 */
	@Nonnull
	Map<String, EntitySchemaContract> getEntitySchemaIndex();

	/**
	 * Returns {@link EntitySchemaContract} for passed `entityType` or throws {@link IllegalArgumentException} if schema for
	 * this type is not yet known.
	 */
	@Nonnull
	Optional<SealedEntitySchema> getEntitySchema(@Nonnull String entityType);

	/**
	 * Determines whether the entity or process is going live. When the catalog is in the process of going live,
	 * no sessions should be created or mutations applied to the catalog.
	 *
	 * @return true if the entity or process is going live, otherwise false.
	 */
	boolean isGoingLive();

	/**
	 * Changes state of the catalog from {@link CatalogState#WARMING_UP} to {@link CatalogState#ALIVE}.
	 *
	 * @see CatalogState
	 */
	@Nonnull
	CatalogContract goLive();

	/**
	 * Creates new publisher that emits {@link ChangeCatalogCapture}s that match the request. Change catalog capture
	 * operates on WAL (Write Ahead Log) and can be enabled only when the catalog is in {@link CatalogState#ALIVE} state.
	 *
	 * The resume position of the request is checked against the incarnation of this catalog before the publisher is
	 * created: a position recorded on another incarnation of the catalog, or lying more than one version past the last
	 * version the catalog has finalized, is refused synchronously.
	 *
	 * @param request defines what events are captured
	 * @return publisher that emits {@link ChangeCatalogCapture}s that match the request
	 * @throws CatalogNotAliveException when the catalog is not in {@link CatalogState#ALIVE} state
	 * @throws ChangeCaptureResumePositionInvalidException when the resume position of the request cannot be served
	 */
	@Nonnull
	ChangeCapturePublisher<ChangeCatalogCapture> registerChangeCatalogCapture(@Nonnull ChangeCatalogCaptureRequest request)
		throws CatalogNotAliveException, ChangeCaptureResumePositionInvalidException;

	/**
	 * Method checks whether there are new records in the WAL that haven't been incorporated into the catalog yet and
	 * processes them. The method returns completable future that is completed when all records are processed.
	 */
	void processWriteAheadLog(@Nonnull Consumer<CatalogContract> updatedCatalog);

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
	@Nonnull
	MaterializedVersionBlock getLastCatalogVersionBefore(@Nullable OffsetDateTime moment) throws TemporalDataNotAvailableException;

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
	 * Retrieves a stream of committed mutations starting with a {@link TransactionMutation} that will transition
	 * the catalog to the given version. The stream goes through all the mutations in this transaction and continues
	 * forward with next transaction after that until the end of the WAL.
	 *
	 * BEWARE! Stream implements {@link java.io.Closeable} and needs to be closed to release resources.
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
	 * BEWARE! Stream implements {@link java.io.Closeable} and needs to be closed to release resources.
	 *
	 * @param catalogVersion version of the catalog to start the stream with, if null is provided the stream will start
	 *                       with the last committed transaction
	 * @return a stream containing committed mutations
	 */
	@Nonnull
	Stream<CatalogBoundMutation> getReversedCommittedMutationStream(@Nullable Long catalogVersion);

	/**
	 * Creates a backup task whose result describes the generated zip file.
	 *
	 * A backup task or its future fails with {@link io.evitadb.api.exception.ExportFileTooLargeException} when the
	 * archive would not fit in export storage. Raise the export storage size limit and restart the server to retry.
	 *
	 * @param pastMoment     leave null for creating backup for actual dataset, or specify past moment to create backup for
	 *                       the dataset as it was at that moment
	 * @param catalogVersion precise catalog version to create backup for, or null to create backup for the latest version,
	 *                       when set not null, the pastMoment parameter is ignored
	 * @param includingWAL   if true, the backup will include the Write-Ahead Log (WAL) file and when the catalog is
	 *                       restored, it'll replay the WAL contents locally to bring the catalog to the current state
	 * @param onStart        holds the version being copied against reclamation; the lease it returns is closed by
	 *                       the task's tear-down, whether the backup finished, failed or was never queued
	 * @return the backup task whose result is the generated file descriptor
	 * @throws TemporalDataNotAvailableException when the past data is not available
	 */
	@Nonnull
	ServerTask<?, FileForFetch> backup(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException;

	/**
	 * Builds the very same backup task {@link #backup(OffsetDateTime, Long, boolean, LongFunction)} builds, but
	 * does **not** queue it - for a caller that runs it as one step of a larger sequence rather than on its own.
	 *
	 * **The returned task already holds a version pin, and the caller now owns giving it back.** The task takes
	 * the pin in its constructor and releases it only when it is executed or cancelled, so a task that is built
	 * and then dropped freezes this catalog's retention floor for the rest of its life. A caller that fails to
	 * run it - a rejected submission, an exception while assembling the rest of the sequence - must therefore
	 * cancel it. {@link #backup(OffsetDateTime, Long, boolean, LongFunction)} does exactly that on the submission
	 * path and is the reference for what "own it" means here.
	 *
	 * @param pastMoment     leave null for the current dataset, or specify a past moment to copy the dataset as it
	 *                       was at that moment
	 * @param catalogVersion precise catalog version to copy, or null for the latest; when set, `pastMoment` is ignored
	 * @param includingWAL   if true, the Write-Ahead Log is included and a restore of the result replays it forward
	 * @param onStart        holds the version being copied against reclamation
	 * @return the unqueued backup task
	 * @throws TemporalDataNotAvailableException when the requested historical data is no longer available
	 */
	@Nonnull
	ServerTask<?, FileForFetch> createBackupTask(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException;

	/**
	 * Creates a full backup task whose result describes the generated zip file.
	 * Full backup includes all data files, WAL files, and the catalog header file from the catalog storage.
	 * After restoring catalog from the full backup, the catalog will contain all the data - so you should be able to
	 * create even point-in-time backups from it.
	 *
	 * A backup task or its future fails with {@link io.evitadb.api.exception.ExportFileTooLargeException} when the
	 * archive would not fit in export storage. Raise the export storage size limit and restart the server to retry.
	 *
	 * @param onStart        holds the version being copied against reclamation; the lease it returns is closed by
	 *                       the task's tear-down, whether the backup finished, failed or was never queued
	 * @return the backup task whose result is the generated file descriptor
	 */
	@Nonnull
	ServerTask<?, FileForFetch> fullBackup(
		@Nullable LongFunction<CatalogVersionPin> onStart
	);

	/**
	 * Returns a component-selected snapshot of this catalog's statistics.
	 *
	 * Only the named components are computed; each of them gets an entry in
	 * {@link CatalogStatistics#componentStatus()} saying whether it was delivered and, if not, why.
	 * {@link CatalogStatisticsComponent#IDENTITY} is always delivered, requested or not.
	 *
	 * The result carries **catalog-wide aggregates only** - never a per-collection breakdown. Statistics of a single
	 * entity collection are obtained from {@link EntityCollectionContract#getStatistics(Set)}, and the two are
	 * independent snapshots that may observe different catalog versions.
	 *
	 * @param components the components to compute; at least one must be named
	 * @return the snapshot, carrying the requested components and the status of each
	 * @throws EvitaInvalidUsageException when no component is requested
	 */
	@Nonnull
	CatalogStatistics getStatistics(
		@Nonnull Set<CatalogStatisticsComponent> components
	) throws EvitaInvalidUsageException;

	/**
	 * Returns one page of the indexes this catalog holds itself, filtered and ordered as asked.
	 *
	 * The catalog-level counterpart of {@link EntityCollectionContract#browseIndexes(IndexBrowseCriteria)}, answering
	 * with the same rows under the same criteria so that a client browsing both runs one code path. What it enumerates
	 * is the globally-unique attribute index there is one of per {@link io.evitadb.dataType.Scope} - never a
	 * collection's indexes, which stay behind the collection's own call.
	 *
	 * **This one is cheap, where the collection's is not.** A catalog holds at most one index per scope, so the walk is
	 * over a constant rather than over the data; the criteria's paging and ordering exist to keep the two surfaces
	 * identical rather than because anything here needs bounding.
	 *
	 * @param criteria which indexes to select, in what order, and which page of them to return
	 * @return the requested page, the number of indexes that matched, and the catalog version it was read at
	 */
	@Nonnull
	IndexBrowseResult browseIndexes(@Nonnull IndexBrowseCriteria criteria);

	/**
	 * Describes one index this catalog holds itself - what it occupies on the heap, and how well it discriminates.
	 *
	 * The drill-down that follows {@link #browseIndexes(IndexBrowseCriteria)}, and the catalog-level counterpart of
	 * {@link EntityCollectionContract#describeIndex(int)}. Hand back the {@link BrowsedIndex#indexPrimaryKey()} of the
	 * row that looked worth investigating.
	 *
	 * @param indexPrimaryKey identity of the index to describe, as reported by {@link BrowsedIndex#indexPrimaryKey()}
	 * @return the full description of that one index
	 * @throws IndexNotFoundException when the catalog holds no index under that handle. A catalog index is created
	 *                                lazily per scope, so this ordinarily means nothing globally unique has been written
	 *                                into that scope yet - and unlike a collection's, the handle can start resolving
	 *                                later, to the same logical index it always denoted
	 */
	@Nonnull
	IndexDetail describeIndex(int indexPrimaryKey) throws IndexNotFoundException;

	/**
	 * Returns how often each capability the **catalog schema itself** declares was asked for by queries, against how
	 * often mutations had to maintain it.
	 *
	 * The catalog-level counterpart of {@link EntityCollectionContract#listCapabilityUsage()}, answering with the same
	 * rows so that a client reading both runs one code path. What it reports are the capabilities of the catalog's
	 * **globally-unique attributes** - never a collection's, which stay behind the collection's own call. Those live
	 * here because a query filtering by such an attribute may name no collection at all, being served from the
	 * catalog's own global unique index, and because dropping one of their flags is a catalog schema mutation.
	 *
	 * Every row therefore carries a null {@link SchemaCapabilityUsageStatistics#entityType()} and a null
	 * {@link SchemaCapabilityUsageStatistics#containerName()}: a catalog schema declares no references and no
	 * compounds.
	 *
	 * @return one row per observed capability, empty when nothing has been observed since the catalog was loaded
	 */
	@Nonnull
	List<SchemaCapabilityUsageStatistics> listCapabilityUsage();

	/**
	 * Analyzes sample text using this catalog's schema without opening a session or reading entity data.
	 *
	 * @param analyzerName the name of a built-in or declared analyzer
	 * @param locale the locale used to resolve the analyzer
	 * @param indexText the sample on the index side
	 * @param searchText the sample on the search side, null to use the index text on both sides
	 * @return the ordered analysis rows on each side and the exact-match outcome for each search word
	 * @throws EvitaInvalidUsageException when the analyzer is unknown, a sample exceeds a limit or a step is refused
	 * @throws RuntimeException the catalog's availability error when it is inactive or cannot be loaded
	 */
	@Nonnull
	AnalyzerWalkthrough getAnalyzerWalkthrough(
		@Nonnull String analyzerName,
		@Nonnull Locale locale,
		@Nonnull String indexText,
		@Nullable String searchText
	);

	/**
	 * Terminates catalog instance and frees all claimed resources. Prepares catalog instance to be garbage collected.
	 *
	 * This method is idempotent and may be called multiple times. Only first call is really processed and others are
	 * ignored.
	 */
	void terminate();

	/**
	 * Indicates whether the process or operation has been terminated.
	 *
	 * @return true if the process or operation is terminated, false otherwise.
	 */
	boolean isTerminated();
}
