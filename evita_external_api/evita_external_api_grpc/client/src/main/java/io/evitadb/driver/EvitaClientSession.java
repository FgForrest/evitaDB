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

package io.evitadb.driver;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.Empty;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.linecorp.armeria.client.ClientRequestContext;
import com.linecorp.armeria.common.util.TimeoutMode;
import io.evitadb.api.CatalogState;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SchemaPostProcessor;
import io.evitadb.api.SchemaPostProcessorCapturingResult;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.*;
import io.evitadb.api.exception.ChangeCaptureResumePositionInvalidException.Reason;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.proxy.ProxyFactory;
import io.evitadb.api.proxy.SealedEntityProxy;
import io.evitadb.api.proxy.SealedEntityProxy.Propagation;
import io.evitadb.api.proxy.SealedEntityReferenceProxy;
import io.evitadb.api.query.HeadConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.head.Head;
import io.evitadb.api.query.require.DataInLocales;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.PriceContentMode;
import io.evitadb.api.query.require.SeparateEntityContentRequireContainer;
import io.evitadb.api.query.visitor.FinderVisitor;
import io.evitadb.api.query.visitor.PrettyPrintingVisitor;
import io.evitadb.api.query.visitor.PrettyPrintingVisitor.StringWithParameters;
import io.evitadb.api.requestResponse.EvitaEntityReferenceResponse;
import io.evitadb.api.requestResponse.EvitaEntityResponse;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.DeletedHierarchy;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithAssignedPrimaryKeys;
import io.evitadb.api.requestResponse.data.structure.InitialEntityBuilder;
import io.evitadb.api.requestResponse.progress.Progress;
import io.evitadb.api.requestResponse.progress.ProgressRecord;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor.CatalogSchemaBuilder;
import io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer;
import io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer.AnalysisResult;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.task.Task;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.Scope;
import io.evitadb.driver.cdc.ClientChangeCatalogCaptureProcessor;
import io.evitadb.driver.config.ClientTimeoutOptions;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.exception.EvitaClientServerCallException;
import io.evitadb.driver.exception.EvitaClientTimedOutException;
import io.evitadb.driver.exception.TransportException;
import io.evitadb.driver.interceptor.ClientSessionInterceptor.SessionIdHolder;
import io.evitadb.driver.requestResponse.schema.ClientCatalogSchemaDecorator;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceFutureStub;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceStub;
import io.evitadb.externalApi.grpc.generated.GrpcBackupCatalogRequest.Builder;
import io.evitadb.externalApi.grpc.query.QueryConverter;
import io.evitadb.externalApi.grpc.requestResponse.ErrorInfoConverter;
import io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter;
import io.evitadb.externalApi.grpc.requestResponse.ResponseConverter;
import io.evitadb.externalApi.grpc.requestResponse.cdc.ChangeCaptureConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter.TypeConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.mutation.DelegatingEntityMutationConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.CatalogSchemaConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.EntitySchemaConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.mutation.DelegatingLocalCatalogSchemaMutationConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutationConverter;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ReflectionLookup;
import io.grpc.ClientCall;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.StreamObserver;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.io.Serializable;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer.extractEntityTypeFromClass;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toGrpcOffsetDateTime;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toOffsetDateTime;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toTaskStatus;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toUuid;
import static io.evitadb.externalApi.grpc.requestResponse.cdc.ChangeCaptureConverter.toGrpcChangeCaptureRequest;
import static io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter.SEALED_ENTITY_TYPE_CONVERTER;
import static io.evitadb.utils.Assert.isPremiseValid;
import static io.evitadb.utils.Assert.isTrue;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * The EvitaClientSession implements {@link EvitaSessionContract} interface and aims to behave identically as if the
 * evitaDB is used as an embedded engine. The EvitaClientSession is not thread-safe. It keeps a gRPC session opened,
 * but it doesn't mean that the session on the server side is still alive. Server can close the session due to
 * the timeout and the client will realize this on the next server call attempt.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 * @see EvitaSessionContract
 */
@Slf4j
@NotThreadSafe
@EqualsAndHashCode(of = "sessionId")
@ToString(of = "sessionId")
public class EvitaClientSession implements EvitaSessionContract {
	private static final Scope[] LIVE_SCOPE_ONLY = {Scope.LIVE};

	/**
	 * Evita instance this session is connected to.
	 */
	@Getter private final EvitaClient evita;
	/**
	 * Service class used for tracking tasks on the server side.
	 */
	private final EvitaClientManagement management;
	/**
	 * Reflection lookup is used to speed up reflection operation by memoizing the results for examined classes.
	 */
	private final ReflectionLookup reflectionLookup;
	/**
	 * Schemas as they were when this session was opened, shared with other sessions that see the same ones.
	 */
	private final EvitaEntitySchemaCache sharedSchemaCache;
	/**
	 * Schemas this session sees. The same object as {@link #sharedSchemaCache} until this session changes a schema,
	 * then an object no other session knows, because the change is not committed yet. A writer on a server that does
	 * not report the schema version cannot tell when that happens, so it starts with an object of its own. The close
	 * callback reads it on a transport thread.
	 */
	private volatile EvitaEntitySchemaCache schemaCache;
	/**
	 * Catalog version this session sees. Null until it is first needed when the server does not report it at creation.
	 * Parallel reads of a read-only session share it.
	 */
	@Nullable private volatile Long catalogVersion;
	/**
	 * Entity session service that works with futures.
	 */
	private final EvitaSessionServiceFutureStub evitaSessionServiceFutureStub;
	/**
	 * Entity session service.
	 */
	private final EvitaSessionServiceStub evitaSessionServiceStub;
	/**
	 * Contains reference to the catalog name targeted by queries / mutations from this session.
	 */
	private final String catalogName;
	/**
	 * The cached state of the remote catalog.
	 */
	private final CatalogState catalogState;
	/**
	 * Contains unique identification of this particular Evita session. The id is not currently used, but may be
	 * propagated into the logs in the future.
	 */
	private final UUID sessionId;
	/**
	 * Contains unique catalog id that doesn't change with catalog schema changes - such as renaming.
	 * The id is assigned to the catalog when it is created and never changes.
	 */
	private final UUID catalogId;
	/**
	 * Contains information passed at the time session was created that defines its behaviour
	 */
	private final SessionTraits sessionTraits;
	/**
	 * Contains commit behaviour for this transaction.
	 *
	 * @see CommitBehavior
	 */
	@Getter private final CommitBehavior commitBehaviour;
	/**
	 * Contains commit progress that is initialized only if the client session is closed with requesting transaction
	 * progress updates.
	 */
	private CommitProgressRecord commitProgress;

	/**
	 * Outcome shared with the custom contract editors that this session stored, null until the first one is stored.
	 */
	@Nullable private EditorWriteOutcome editorWriteOutcome;
	/**
	 * Callback that will be called when session is closed.
	 */
	private final Consumer<EvitaClientSession> onTerminationCallback;
	/**
	 * Reference, that allows to access transaction object.
	 */
	private final AtomicReference<EvitaClientTransaction> transactionAccessor = new AtomicReference<>();
	/**
	 * Contains the number of nested session calls, mirroring the embedded session. The root-level frame (level `1`)
	 * represents the client's transaction block (`updateCatalog` / {@link #execute(Function)}); individual operations
	 * invoked inside it run nested (level `2`) and therefore do not mark the transaction rollback-only when they fail.
	 * Only an exception that escapes the root frame uncaught flips the transaction to rollback-only, which the client
	 * then propagates to the server at close time — making a remote session behave 1:1 with an embedded one.
	 */
	private int nestLevel;
	/**
	 * Contains reference to the proxy factory that is used to create proxies for the entities.
	 */
	@Getter private final ProxyFactory proxyFactory;
	/**
	 * Accessor for the client entity schema.
	 */
	private final ClientEntitySchemaAccessor clientEntitySchemaAccessor = new ClientEntitySchemaAccessor();
	/**
	 * Current timeout for the session.
	 */
	private final LinkedList<Timeout> callTimeout = new LinkedList<>();
	/**
	 * Duration to extend the response timeout for each received message.
	 * This helps keep the streaming connection alive as long as messages are being received.
	 */
	private final Duration streamingTimeout;
	/**
	 * Internal close outcome, initialized when the session starts closing and completed after local termination.
	 */
	private CompletableFuture<CommitVersions> closedFuture;
	/**
	 * The shared caller-facing close stage. Local termination depends on the internal future.
	 */
	private CompletableFuture<CommitVersions> publicCloseFuture;
	/**
	 * Snapshot of milestones acknowledged by a commit close RPC, including any implied earlier milestones.
	 */
	private volatile Map<CommitBehavior, CommitVersions> confirmedCommitMilestones = Map.of();
	/**
	 * Timestamp of the last session activity (call).
	 */
	private long lastCall;

	private static <S extends Serializable> Query assertRequestMakesSenseAndEntityTypeIsPresent(@Nonnull Query query, @Nonnull Class<S> expectedType, @Nonnull ReflectionLookup reflectionLookup) {
		if (EntityContract.class.isAssignableFrom(expectedType) &&
			(query.getRequire() == null ||
				FinderVisitor.findConstraints(query.getRequire(), EntityFetch.class::isInstance, SeparateEntityContentRequireContainer.class::isInstance).isEmpty())) {
			throw new EvitaInvalidUsageException(
				"Method call expects `" + expectedType + "` in result, yet it doesn't define `entityFetch` " +
					"in the requirements. This would imply that only entity references " +
					"will be returned by the server!"
			);
		}
		if (query.getCollection() == null) {
			return extractEntityTypeFromClass(expectedType, reflectionLookup)
				.map(
					entityType -> Query.query(
						mergeEntityTypeIntoHead(query.getHead(), entityType),
						query.getFilterBy(),
						query.getOrderBy(),
						query.getRequire()
					).normalizeQuery()
				)
				.orElseGet(query::normalizeQuery);
		} else {
			return query.normalizeQuery();
		}
	}

	/**
	 * Adds the locales the enriched entity reports when the requirements select none, as the embedded session does:
	 * the server then fetches the named localized data in those locales instead of refusing them. An entity that
	 * reports no locale gets `dataInLocales()` with no locale, which selects all of them.
	 *
	 * @param entity       the entity or the proxy being enriched
	 * @param requirements the content requirements of the caller
	 * @return the requirements of the caller, with `dataInLocales` added when they hold none
	 */
	@Nonnull
	private static EntityContentRequire[] propagateOriginalLocales(
		@Nonnull Serializable entity,
		@Nonnull EntityContentRequire[] requirements
	) {
		for (final EntityContentRequire requirement : requirements) {
			if (requirement instanceof DataInLocales) {
				return requirements;
			}
		}
		final Set<Locale> locales;
		if (entity instanceof EntityContract contract) {
			locales = contract.getLocales();
		} else if (entity instanceof SealedEntityProxy proxy) {
			locales = proxy.entity().getLocales();
		} else {
			locales = Set.of();
		}
		// the caller's array may be typed narrower than `EntityContentRequire[]` and could not hold `dataInLocales`
		final EntityContentRequire[] result =
			Arrays.copyOf(requirements, requirements.length + 1, EntityContentRequire[].class);
		result[requirements.length] = dataInLocales(locales.toArray(new Locale[0]));
		return result;
	}

	/**
	 * Combines the entity type derived from the expected result type with the header the caller wrote.
	 *
	 * Omitting the {@link io.evitadb.api.query.head.Collection} from the header is a legitimate caller shape - the
	 * entity type then comes from the model class instead - so the header must be completed, not replaced. Everything
	 * else the caller put there, {@link io.evitadb.api.query.head.Label labels} above all, is theirs and has to reach
	 * the server; the query string is the only channel it has.
	 *
	 * @param head       the header the caller supplied, may be null
	 * @param entityType the entity type derived from the expected result type
	 * @return a header naming the collection first, followed by whatever the caller's header carried
	 */
	@Nonnull
	private static HeadConstraint mergeEntityTypeIntoHead(@Nullable HeadConstraint head, @Nonnull String entityType) {
		if (head == null) {
			return collection(entityType);
		} else if (head instanceof Head headContainer) {
			return new Head(
				ArrayUtils.mergeArrays(
					new HeadConstraint[]{collection(entityType)},
					headContainer.getChildren()
				)
			);
		} else {
			return new Head(collection(entityType), head);
		}
	}

	/**
	 * Makes sure the requirements sent to the server ask for the entity body. The server answers a call without any
	 * requirement with a mere entity reference, so a caller that wants the entity but none of its content has to send
	 * a requirement that adds nothing to the body.
	 *
	 * @param require the content requirements of the caller
	 * @return the requirements of the caller, or a single requirement without any effect when there are none
	 */
	@Nonnull
	private static EntityContentRequire[] requireEntityBody(@Nonnull EntityContentRequire[] require) {
		return require.length == 0 ?
			new EntityContentRequire[]{priceContent(PriceContentMode.NONE)} : require;
	}

	/**
	 * Converts a given entity of type {@code T} into an {@link EntityReference}.
	 *
	 * @param <T>    The type of the entity, which must be a {@link Serializable}.
	 * @param entity The entity to be converted. Must not be null.
	 * @return An {@link EntityReference} representing the given entity.
	 * @throws EvitaInvalidUsageException if the entity type is unsupported.
	 */
	@Nonnull
	private static <T extends Serializable> EntityReference toEntityReference(@Nonnull T entity) {
		final EntityReference entityReference;
		if (entity instanceof EntityClassifier entityClassifier) {
			entityReference = new EntityReference(
				entityClassifier.getType(),
				Objects.requireNonNull(entityClassifier.getPrimaryKey())
			);
		} else if (entity instanceof SealedEntityProxy sealedEntityProxy) {
			entityReference = new EntityReference(
				sealedEntityProxy.entity().getType(),
				Objects.requireNonNull(sealedEntityProxy.entity().getPrimaryKey())
			);
		} else {
			throw new EvitaInvalidUsageException(
				"Unsupported entity type `" + entity.getClass() + "`! The class doesn't implement EntityClassifier nor represents a SealedEntityProxy!",
				"Unsupported entity type!"
			);
		}
		return entityReference;
	}

	/**
	 * Creates a session bound to a single catalog on the server.
	 *
	 * The two channels are **not** interchangeable: only {@link EvitaClientChannel.Unary} carries the retry
	 * decorator, which freezes a call's response-timeout budget at call start and therefore defeats the
	 * per-message re-arm this class performs in {@link #goLiveAndCloseWithProgress}, {@link #closeNow},
	 * {@link #closeNowWithProgress} and the streaming observers below. That is why they are distinct types -
	 * building {@link EvitaSessionServiceStub} from the unary channel now fails to compile instead of silently
	 * reintroducing the 15 s cap of issue #1388.
	 *
	 * There is deliberately no capture-channel parameter: the capture stub is session-independent and shared
	 * client-wide, obtained from {@link EvitaClient#sessionCaptureStub()}.
	 *
	 * @param evita            the owning client
	 * @param catalogVersion   opening catalog version, or null when the server omits it
	 * @param unaryChannel     channel for the session's unary request/response stub, with retries
	 * @param streamingChannel channel for the session's streaming stub, deliberately *without* retries
	 */
	public EvitaClientSession(
		@Nonnull EvitaClient evita,
		@Nonnull EvitaClientManagement management,
		@Nonnull ProxyFactory proxyFactory,
		@Nonnull EvitaEntitySchemaCache schemaCache,
		@Nonnull EvitaClientChannel.Unary unaryChannel,
		@Nonnull EvitaClientChannel.Streaming streamingChannel,
		@Nonnull String catalogName,
		@Nonnull CatalogState catalogState,
		@Nonnull UUID catalogId,
		@Nullable Long catalogVersion,
		@Nonnull UUID sessionId,
		@Nonnull CommitBehavior commitBehaviour,
		@Nonnull SessionTraits sessionTraits,
		@Nonnull Consumer<EvitaClientSession> onTerminationCallback,
		@Nonnull Timeout timeout
	) {
		this.evita = evita;
		this.management = management;
		this.reflectionLookup = evita.getReflectionLookup();
		this.proxyFactory = proxyFactory;
		this.sharedSchemaCache = schemaCache;
		this.catalogVersion = catalogVersion;
		this.evitaSessionServiceFutureStub = unaryChannel.stub(EvitaSessionServiceFutureStub.class);
		this.evitaSessionServiceStub = streamingChannel.stub(EvitaSessionServiceStub.class);
		this.catalogName = catalogName;
		this.catalogState = catalogState;
		this.commitBehaviour = commitBehaviour;
		this.catalogId = catalogId;
		this.sessionId = sessionId;
		this.sessionTraits = sessionTraits;
		this.schemaCache = sessionTraits.isReadWrite() && schemaCache.isUnversioned() ?
			schemaCache.copy() : schemaCache;
		this.onTerminationCallback = onTerminationCallback;
		this.callTimeout.add(timeout);

		final EvitaClientConfiguration configuration = evita.getConfiguration();
		final ClientTimeoutOptions timeouts = configuration.timeouts();
		this.streamingTimeout = Duration.of(
			timeouts.streamingTimeout(),
			timeouts.streamingTimeoutUnit().toChronoUnit()
		);
	}

	@Nonnull
	@Override
	public UUID getId() {
		return this.sessionId;
	}

	@Nonnull
	@Override
	public UUID getCatalogId() {
		return this.catalogId;
	}

	@Nonnull
	@Override
	public SealedCatalogSchema getCatalogSchema() {
		assertActive();
		return this.schemaCache.getLatestCatalogSchema(
			this::fetchCatalogSchema,
			this.clientEntitySchemaAccessor
		);
	}

	@Nonnull
	@Override
	public String getCatalogName() {
		return this.catalogName;
	}

	@Nonnull
	@Override
	public CatalogState getCatalogState() {
		return this.catalogState;
	}

	@Override
	public long getCatalogVersion() {
		assertActive();
		if (this.catalogVersion == null) {
			fetchCatalogSchema();
		}
		return this.catalogVersion;
	}

	@Override
	public boolean isActive() {
		return this.closedFuture == null;
	}

	/**
	 * {@inheritDoc}
	 *
	 * The expected rollback of a dry-run session is quiet.
	 */
	@Override
	public void close() {
		try {
			closeWhen(getCommitBehavior());
		} catch (CompletionException ex) {
			if (!isDryRun() || !(ex.getCause() instanceof RollbackException)) {
				throw ex;
			}
		}
	}

	/**
	 * {@inheritDoc}
	 *
	 * Overridden to route through {@link #closeNowWithProgress()} rather than the
	 * single-response {@link #closeNow(CommitBehavior)}. The progress variant
	 * streams intermediate milestone messages from the server, and every received
	 * message restarts the Armeria response deadline via {@link TimeoutMode#SET_FROM_NOW}.
	 * This means the caller is bounded by "no server activity for
	 * {@link ClientTimeoutOptions#streamingTimeout()}" - a commit that legitimately
	 * takes longer than the streaming timeout to reach the requested behaviour keeps
	 * the call alive as long as progress keeps flowing, while a silent/dead connection
	 * unblocks the caller once the streaming timeout elapses without activity.
	 *
	 * @param commitBehaviour the phase to wait for
	 * @return the versions received at the requested phase
	 * @throws java.util.concurrent.CompletionException if the close fails before reaching the requested phase - with
	 *         {@link InstanceTerminatedException} as the cause when the server answers that it has already
	 *         terminated the session
	 */
	@Nonnull
	@Override
	public CommitVersions closeWhen(@Nonnull CommitBehavior commitBehaviour) {
		return closeNowWithProgress()
			.on(commitBehaviour)
			.toCompletableFuture()
			.join();
	}

	/**
	 * {@inheritDoc}
	 *
	 * Successful go-live resolves every commit milestone with the catalog and schema versions returned by the server.
	 *
	 * @param progressObserver optional observer for go-live completion percentages
	 * @return progress of the go-live operation, including the final commit versions
	 * @throws InstanceTerminatedException if the session is inactive
	 */
	@Nonnull
	@Override
	public Progress<CommitVersions> goLiveAndCloseWithProgress(@Nullable IntConsumer progressObserver) {
		assertActive();

		final ProgressRecord<CommitVersions> goLiveProgress = new ProgressRecord<>(
			"Making catalog `" + this.catalogName + "` alive",
			progressObserver
		);

		// wire the termination callback chain so that stream completion (or error) removes
		// the session from EvitaClient.activeSessions via onTerminationCallback
		final CompletableFuture<CommitVersions> closeFuture = closeInternally();
		final Duration timeout = this.streamingTimeout;

		try {
			executeWithStreamingEvitaSessionService(
				evitaSessionService -> {
					final StreamObserver<GrpcGoLiveAndCloseWithProgressResponse> observer = new StreamObserver<>() {
						private long catalogVersion = -1;
						private int catalogSchemaVersion = -1;

						@Override
						public void onNext(GrpcGoLiveAndCloseWithProgressResponse grpcResponse) {
							goLiveProgress.updatePercentCompleted(
								grpcResponse.getProgressInPercent()
							);

							this.catalogVersion = grpcResponse.getCatalogVersion();
							this.catalogSchemaVersion = grpcResponse.getCatalogSchemaVersion();

							// restart the response deadline from now so a silent stream unblocks the
							// caller within `streamingTimeout` of the last event, regardless of how
							// many events have already been received
							ClientRequestContext.current().setResponseTimeout(TimeoutMode.SET_FROM_NOW, timeout);
						}

						@Override
						public void onError(Throwable throwable) {
							final Throwable failure = mapCloseFailure(throwable);
							closeFuture.completeExceptionally(failure);
							goLiveProgress.completeExceptionally(failure);
						}

						@Override
						public void onCompleted() {
							try {
								final CommitVersions commitVersions = new CommitVersions(
									this.catalogVersion, this.catalogSchemaVersion
								);

								final CommitProgressRecord cpr = new CommitProgressRecord();
								cpr.complete(commitVersions);
								EvitaClientSession.this.commitProgress = cpr;

								// completing the close future triggers onTerminationCallback which
								// removes this session from EvitaClient.activeSessions
								closeFuture.complete(commitVersions);
								goLiveProgress.complete(commitVersions);
							} catch (Exception e) {
								closeFuture.completeExceptionally(e);
								goLiveProgress.completeExceptionally(e);
							}
						}
					};
					evitaSessionService.goLiveAndCloseWithProgress(
						Empty.newBuilder().build(),
						observer
					);
					return null;
				}
			);
		} catch (RuntimeException ex) {
			// the stream was never successfully started — without this the observer would
			// never be attached and any caller awaiting the progress or the close future
			// would sit forever; both completeExceptionally calls are idempotent
			if (!closeFuture.isDone()) {
				closeFuture.completeExceptionally(ex);
			}
			goLiveProgress.completeExceptionally(ex);
			throw ex;
		}

		return goLiveProgress;
	}

	/**
	 * {@inheritDoc}
	 *
	 * Like {@link #registerChangeCatalogCapture(ChangeCatalogCaptureRequest)}, this is an **asynchronous,
	 * ungated** session call: the observer is attached to the streaming stub and the method returns the
	 * close stage without waiting for the server. It is safe only because the session is
	 * being torn down — no further call may be issued on it — so there is nothing left to order against. Do
	 * not copy the shape into a call that leaves the session usable; see
	 * {@link #registerChangeCatalogCapture(ChangeCatalogCaptureRequest)} for the serialization invariant.
	 *
	 * The server answers `UNAUTHENTICATED` when the session is missing or inactive, for example after it
	 * suspends the catalog. The returned stage then fails with {@link InstanceTerminatedException}.
	 *
	 * All calls share the same stage. Completing that stage locally, for example with `orTimeout`, affects its
	 * waiters. The session still terminates when the server answers.
	 */
	@Nonnull
	@Override
	public CompletionStage<CommitVersions> closeNow(@Nonnull CommitBehavior commitBehaviour) {
		if (isActive()) {
			final boolean rollback = isLocallyRollbackOnly();
			final CompletableFuture<CommitVersions> result = closeInternally();
			final Duration timeout = this.streamingTimeout;

			try {
				executeWithStreamingEvitaSessionService(
					evitaSessionService -> {
						final StreamObserver<GrpcCloseResponse> observer = new StreamObserver<>() {
							@Override
							public void onNext(GrpcCloseResponse grpcResponse) {
								final CommitVersions versions = new CommitVersions(
									grpcResponse.getCatalogVersion(), grpcResponse.getCatalogSchemaVersion()
								);
								confirmCommitMilestone(commitBehaviour, versions);
								result.complete(versions);
								// restart the response deadline from now so a silent stream unblocks the
								// caller within `streamingTimeout` of the last event, regardless of how
								// many events have already been received
								ClientRequestContext.current().setResponseTimeout(TimeoutMode.SET_FROM_NOW, timeout);
							}

							@Override
							public void onError(Throwable throwable) {
								result.completeExceptionally(mapCloseFailure(throwable));
							}

							@Override
							public void onCompleted() {
								if (!result.isDone()) {
									result.completeExceptionally(
										new GenericEvitaInternalError(
											"Server completed the close stream without sending final commit versions! This should never happen and indicates a bug in the server implementation.",
											"Unexpected end of close progress stream!"
										)
									);
								}
							}
						};
						evitaSessionService.close(
							GrpcCloseRequest.newBuilder()
								.setCatalogName(this.catalogName)
								.setCommitBehaviour(EvitaEnumConverter.toGrpcCommitBehavior(commitBehaviour))
								// discard the transaction on the server when the block failed uncaught (1:1 embedded)
								.setRollback(rollback)
								.build(),
							observer
						);
						return null;
					}
				);
			} catch (RuntimeException ex) {
				// the stream was never successfully started — without this the observer would
				// never be attached and any caller awaiting `closedFuture` (or a commitProgress
				// synthesized from it by a later closeNowWithProgress call) would sit forever
				if (!result.isDone()) {
					result.completeExceptionally(ex);
				}
				throw ex;
			}
		}
		return this.publicCloseFuture;
	}

	/**
	 * {@inheritDoc}
	 *
	 * **Session-call serialization invariant.** This is the one session-bound call that does not block on
	 * a server response: it hands the subscriber to the *asynchronous* stub and returns immediately, so on
	 * its own it gives no guarantee that the server-side registration has happened by the time it returns.
	 * Ordering nevertheless holds — but only because its sole caller,
	 * {@link io.evitadb.driver.cdc.ClientChangeCapturePublisher#subscribe}, gates it with a blocking
	 * `awaitAcknowledgement()` immediately afterwards. Session calls are therefore serialized **by one
	 * deliberate gate, not by construction**.
	 *
	 * Two consequences that are easy to break:
	 *
	 * 1. Any new asynchronous session API must either block on its own server acknowledgement or be gated
	 *    the same way. Without that, a caller's next same-session call races the still-pending registration
	 *    on the server request pool (surfacing as a concurrent-session-access error), or a mutation fires
	 *    before the subscriber is wired into the change observer and its event is silently missed.
	 * 2. Change-data-capture streams run on their own channel (see `EvitaClient#cdcGrpcClientBuilder`), so
	 *    this session-bound call travels a *different connection* from the rest of its session's calls, and
	 *    HTTP/2 guarantees ordering only within a connection. The acknowledgement gate is what makes that
	 *    safe; `ClientChangeCapturePublisherTest` asserts it, and that test is a prerequisite of the split
	 *    channel rather than a nice-to-have.
	 *
	 * The same "asynchronous, ungated" shape applies to {@link #closeNow(CommitBehavior)} and
	 * {@link #closeNowWithProgress()}.
	 */
	@Nonnull
	@Override
	public ChangeCapturePublisher<ChangeCatalogCapture> registerChangeCatalogCapture(@Nonnull ChangeCatalogCaptureRequest request) {
		final EvitaClient.CatalogBoundCaptureKey key = new EvitaClient.CatalogBoundCaptureKey(
			this.catalogName, request
		);
		//noinspection unchecked
		return (ChangeCapturePublisher<ChangeCatalogCapture>) this.evita.activePublishers.compute(
			key,
			(theKey, existingInstance) ->
				existingInstance == null || existingInstance.isClosed() ?
					new ClientChangeCatalogCaptureProcessor(
						this.evita.getConfiguration().changeCaptureQueueSize(),
						this.streamingTimeout,
						// capture callbacks get their own executor - never the shared client pool
						this.evita.cdcCallbackExecutor(),
						request,
						subscriber -> {
							final AsyncCallFunction<EvitaSessionServiceStub, Void> callFunction = evitaService -> {
								evitaService.registerChangeCatalogCapture(
									ChangeCaptureConverter.toGrpcChangeCatalogCaptureRequest(request),
									subscriber
								);
								return null;
							};
							// the stream belongs to the catalog of the session it is registered in - bound before the
							// RPC starts, because the acknowledgement checked against it may arrive on another thread
							// before the call below returns
							if (this.isActive()) {
								subscriber.bindRegisteringCatalogId(this.catalogId);
								executeWithStreamingEvitaCdcSessionService(callFunction);
							} else {
								// when current session is no longer active, create new one - possibly in another
								// incarnation of the catalog, if it has been replaced since this session was opened
								final EvitaClientSession session = this.evita.createSession(
									new SessionTraits(this.catalogName)
								);
								// and register the change capture on it
								subscriber.bindRegisteringCatalogId(session.getCatalogId());
								session.executeWithStreamingEvitaCdcSessionService(callFunction);
							}
						},
						publisher -> this.evita.activePublishers.remove(key, publisher)
					) : existingInstance
		);
	}

	/**
	 * {@inheritDoc}
	 *
	 * The second **asynchronous, ungated** session call — see {@link #closeNow(CommitBehavior)} for why the
	 * missing acknowledgement gate is acceptable on a teardown path, and
	 * {@link #registerChangeCatalogCapture(ChangeCatalogCaptureRequest)} for the serialization invariant that
	 * any new asynchronous session API must respect.
	 *
	 * The server answers `UNAUTHENTICATED` when the session is missing or inactive, for example after it
	 * suspends the catalog. Every milestone of the returned progress then fails with
	 * {@link InstanceTerminatedException}.
	 */
	@Nonnull
	@Override
	public CommitProgress closeNowWithProgress() {
		if (isActive()) {
			final boolean rollback = isLocallyRollbackOnly();
			final CompletableFuture<CommitVersions> result = closeInternally();
			this.commitProgress = new CommitProgressRecord(
				(commitVersions, throwable) -> {
					if (throwable == null) {
						result.complete(commitVersions);
					} else {
						result.completeExceptionally(throwable);
					}
				}
			);
			final Duration timeout = this.streamingTimeout;

			try {
				executeWithStreamingEvitaSessionService(
					evitaSessionService -> {
						final StreamObserver<GrpcCloseWithProgressResponse> observer = new StreamObserver<>() {
							@Override
							public void onNext(GrpcCloseWithProgressResponse grpcResponse) {
								final CommitVersions commitVersions = new CommitVersions(
									grpcResponse.getCatalogVersion(),
									grpcResponse.getCatalogSchemaVersion()
								);
								final CommitBehavior milestone = switch (grpcResponse.getFinishedPhase()) {
									case CONFLICTS_RESOLVED -> CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
									case WAL_PERSISTED -> CommitBehavior.WAIT_FOR_WAL_PERSISTENCE;
									case CHANGES_VISIBLE -> CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
									case UNRECOGNIZED -> null;
								};
								if (milestone != null) {
									confirmCommitMilestone(milestone, commitVersions);
									EvitaClientSession.this.commitProgress.complete(milestone, commitVersions);
								}
								// restart the response deadline from now so a silent stream unblocks the
								// caller within `streamingTimeout` of the last event, regardless of how
								// many events have already been received
								ClientRequestContext.current().setResponseTimeout(TimeoutMode.SET_FROM_NOW, timeout);
							}

							@Override
							public void onError(Throwable throwable) {
								// an error that follows the confirmation of the commit changes nothing
								if (!EvitaClientSession.this.commitProgress.isDone()) {
									discardEditorWrites();
								}
								EvitaClientSession.this.commitProgress.completeExceptionally(
									mapCloseFailure(throwable)
								);
							}

							@Override
							public void onCompleted() {
								// the caller may have completed the stages itself, the session still has to end
								if (!result.isDone() || !EvitaClientSession.this.commitProgress.isDone()) {
									discardEditorWrites();
									EvitaClientSession.this.commitProgress.completeExceptionally(
										new GenericEvitaInternalError(
											"Server completed the commit progress stream without sending final commit versions! This should never happen and indicates a bug in the server implementation.",
											"Unexpected end of commit progress stream!"
										)
									);
								}
							}
						};
						evitaSessionService.closeWithProgress(
							GrpcCloseWithProgressRequest.newBuilder()
								.setCatalogName(this.catalogName)
								// discard the transaction on the server when the block failed uncaught (1:1 embedded)
								.setRollback(rollback)
								.build(),
							observer
						);
						return null;
					}
				);
			} catch (RuntimeException ex) {
				// the stream was never successfully started — without this the observer would
				// never be attached, the three stages would stay pending and any caller awaiting
				// this record would sit in `CompletableFuture.join()` forever
				if (!this.commitProgress.isDone()) {
					discardEditorWrites();
					this.commitProgress.completeExceptionally(ex);
				}
				throw ex;
			}
		} else if (this.commitProgress == null) {
			// Session is already closing via a different path (closeNow() or
			// goLiveAndCloseWithProgress()) that populated closedFuture but has not
			// yet produced a commitProgress record. Synthesize one wired to the
			// existing closedFuture so we honor the @Nonnull contract instead of
			// tripping callers like closeWhen() with an NPE. The synthetic is also
			// time-bounded — a dangling closedFuture (e.g. a previous closeNow stream
			// that died without firing any observer method) would otherwise leave this
			// record pending forever. copy() yields a detached dependent future so
			// orTimeout does not mutate the shared closedFuture (which would make
			// every other consumer of closedFuture susceptible to the same timeout).
			final CommitProgressRecord synthetic = new CommitProgressRecord();
			this.closedFuture
				.copy()
				.orTimeout(this.streamingTimeout.toMillis(), TimeUnit.MILLISECONDS)
				.whenComplete((commitVersions, throwable) -> {
					if (throwable != null) {
						discardEditorWrites();
						synthetic.completeExceptionally(throwable);
					} else {
						synthetic.complete(commitVersions);
					}
				});
			this.commitProgress = synthetic;
		}
		return this.commitProgress;
	}

	@Override
	public int updateCatalogSchema(@Nonnull CatalogSchemaBuilder catalogSchemaBuilder) throws SchemaAlteringException {
		assertActive();
		assertTargetsThisCatalog(catalogSchemaBuilder);
		return catalogSchemaBuilder.toMutation()
			.map(mutation -> updateCatalogSchema(mutation.getSchemaMutations()))
			.orElseGet(() -> getCatalogSchema().version());
	}

	@Nonnull
	@Override
	public SealedCatalogSchema updateAndFetchCatalogSchema(
		@Nonnull CatalogSchemaBuilder catalogSchemaBuilder
	) throws SchemaAlteringException {
		assertActive();
		assertTargetsThisCatalog(catalogSchemaBuilder);
		return catalogSchemaBuilder.toMutation()
			.map(mutation -> updateAndFetchCatalogSchema(mutation.getSchemaMutations()))
			.orElseGet(this::getCatalogSchema);
	}

	@Nonnull
	@Override
	public EntitySchemaBuilder defineEntitySchema(@Nonnull String entityType) {
		assertActive();
		final SealedEntitySchema newEntitySchema = executeInTransactionIfPossible(session -> {
			final GrpcDefineEntitySchemaRequest request = GrpcDefineEntitySchemaRequest.newBuilder()
				.setEntityType(entityType)
				.build();

			final GrpcDefineEntitySchemaResponse response = executeSchemaChange(evitaSessionService ->
				evitaSessionService.defineEntitySchema(request)
			);

			final EntitySchema theSchema = EntitySchemaConverter.convert(response.getEntitySchema());
			this.schemaCache.setLatestEntitySchema(theSchema);
			return new EntitySchemaDecorator(this::getCatalogSchema, theSchema);
		});
		return newEntitySchema.openForWrite();
	}

	@Nonnull
	@Override
	public SealedEntitySchema defineEntitySchemaFromModelClass(@Nonnull Class<?> modelClass) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				final ClassSchemaAnalyzer classSchemaAnalyzer = new ClassSchemaAnalyzer(modelClass, this.reflectionLookup);
				final CatalogSchemaEditor.CatalogSchemaBuilder catalogBuilder = session.getCatalogSchema().openForWrite();
				final AnalysisResult analysisResult = classSchemaAnalyzer.analyze(this, catalogBuilder);
				updateCatalogSchema(analysisResult.mutations());
				return getEntitySchemaOrThrowException(analysisResult.entityType());
			}
		);
	}

	@Nonnull
	@Override
	public SealedEntitySchema defineEntitySchemaFromModelClass(@Nonnull Class<?> modelClass, @Nonnull SchemaPostProcessor postProcessor) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				final ClassSchemaAnalyzer classSchemaAnalyzer = new ClassSchemaAnalyzer(modelClass, this.reflectionLookup, postProcessor);
				final CatalogSchemaEditor.CatalogSchemaBuilder catalogBuilder = session.getCatalogSchema().openForWrite();
				final AnalysisResult analysisResult = classSchemaAnalyzer.analyze(this, catalogBuilder);
				if (postProcessor instanceof SchemaPostProcessorCapturingResult capturingResult) {
					capturingResult.captureResult(analysisResult.mutations());
				}
				updateCatalogSchema(analysisResult.mutations());
				return getEntitySchemaOrThrowException(analysisResult.entityType());
			}
		);
	}

	@Nonnull
	@Override
	public Optional<SealedEntitySchema> getEntitySchema(@Nonnull String entityType) {
		assertActive();
		return this.schemaCache.getLatestEntitySchema(entityType, this::fetchEntitySchema, this::getCatalogSchema);
	}

	@Nonnull
	@Override
	public Optional<SealedEntitySchema> getEntitySchema(@Nonnull Class<?> modelClass) throws EntityClassInvalidException {
		return getEntitySchema(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Nonnull
	@Override
	public SealedEntitySchema getEntitySchemaOrThrowException(@Nonnull String entityType) throws CollectionNotFoundException {
		assertActive();
		return getEntitySchema(entityType)
			.orElseThrow(() -> new CollectionNotFoundException(entityType));
	}

	@Nonnull
	@Override
	public SealedEntitySchema getEntitySchemaOrThrowException(@Nonnull Class<?> modelClass) throws CollectionNotFoundException, EntityClassInvalidException {
		return getEntitySchemaOrThrowException(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Nonnull
	@Override
	public Set<String> getAllEntityTypes() {
		assertActive();
		final GrpcEntityTypesResponse grpcResponse = executeWithBlockingEvitaSessionService(evitaSessionService ->
			evitaSessionService.getAllEntityTypes(Empty.newBuilder().build())
		);
		return new LinkedHashSet<>(
			grpcResponse.getEntityTypesList()
		);
	}

	@Nonnull
	@Override
	public <S extends Serializable> Optional<S> queryOne(@Nonnull Query query, @Nonnull Class<S> expectedType) throws UnexpectedResultException, UnexpectedResultCountException, InstanceTerminatedException {
		final EvitaRequest evitaRequest = new EvitaRequest(
			query,
			OffsetDateTime.now(),
			expectedType,
			extractEntityTypeFromClass(expectedType, this.reflectionLookup).orElse(null)
		);
		return queryOneInternal(query, expectedType, evitaRequest, this::createEntityProxy);
	}

	@Nonnull
	@Override
	public <S extends Serializable> List<S> queryList(@Nonnull Query query, @Nonnull Class<S> expectedType) throws UnexpectedResultException, InstanceTerminatedException {
		final EvitaRequest evitaRequest = new EvitaRequest(
			query,
			OffsetDateTime.now(),
			expectedType,
			extractEntityTypeFromClass(expectedType, this.reflectionLookup).orElse(null)
		);
		return queryListInternal(query, expectedType, evitaRequest, this::createEntityProxy);
	}

	@Nonnull
	@Override
	public <S extends Serializable, T extends EvitaResponse<S>> T query(@Nonnull Query query, @Nonnull Class<S> expectedType) throws UnexpectedResultException, InstanceTerminatedException {
		assertActive();
		final Query finalQuery = assertRequestMakesSenseAndEntityTypeIsPresent(query, expectedType, this.reflectionLookup);
		final StringWithParameters stringWithParameters = finalQuery.toStringWithParameterExtraction();
		final GrpcQueryResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.query(
					GrpcQueryRequest.newBuilder()
						.setQuery(stringWithParameters.query())
						.addAllPositionalQueryParams(
							stringWithParameters.parameters()
								.stream()
								.map(QueryConverter::convertQueryParam)
								.toList()
						)
						.build()
				)
		);
		if (EntityReferenceContract.class.isAssignableFrom(expectedType)) {
			final int[] primaryKeys = grpcResponse.getRecordPage().getEntityReferencesList().stream()
				.mapToInt(GrpcEntityReference::getPrimaryKey)
				.toArray();
			final DataChunk<EntityReference> recordPage = ResponseConverter.convertToDataChunk(
				grpcResponse,
				grpcRecordPage -> EntityConverter.toEntityReferences(grpcRecordPage.getEntityReferencesList())
			);
			//noinspection unchecked
			return (T) new EvitaEntityReferenceResponse(
				finalQuery, recordPage, primaryKeys,
				getEvitaResponseExtraResults(
					grpcResponse,
					new EvitaRequest(
						finalQuery,
						OffsetDateTime.now(),
						EntityReference.class,
						null
					)
				)
			);
		} else {
			final String expectedEntityType = ofNullable(finalQuery.getCollection())
				.map(io.evitadb.api.query.head.Collection::getEntityType)
				.orElse(null);

			final int[] primaryKeys;
			final DataChunk<S> recordPage;
			primaryKeys = grpcResponse.getRecordPage().getSealedEntitiesList().stream()
				.mapToInt(GrpcSealedEntity::getPrimaryKey)
				.toArray();
			// convert to Sealed entities
			recordPage = ResponseConverter.convertToDataChunk(
				grpcResponse,
				grpcRecordPage -> EntityConverter.toEntities(
					grpcRecordPage.getSealedEntitiesList(),
					new EvitaRequest(
						finalQuery,
						OffsetDateTime.now(),
						expectedType,
						expectedEntityType
					),
					(entityType, schemaVersion) -> this.schemaCache.getEntitySchemaOrThrowException(
						entityType, schemaVersion, this::fetchEntitySchema, this::getCatalogSchema
					),
					expectedType,
					this::createEntityProxy
				)
			);

			//noinspection unchecked
			return (T) new EvitaEntityResponse<>(
				finalQuery, recordPage, primaryKeys,
				getEvitaResponseExtraResults(
					grpcResponse,
					new EvitaRequest(
						finalQuery,
						OffsetDateTime.now(),
						expectedType,
						expectedEntityType
					)
				)
			);
		}
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> getEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return getEntity(entityType, primaryKey, LIVE_SCOPE_ONLY, require);
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> getEntity(@Nonnull String entityType, int primaryKey, @Nonnull Scope[] scopes, EntityContentRequire... require) {
		isTrue(scopes.length > 0, "At least one scope must be provided!");

		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityType),
				filterBy(
					entityPrimaryKeyInSet(primaryKey),
					scope(scopes)
				),
				require(
					entityFetch(require)
				)
			),
			OffsetDateTime.now(),
			SealedEntity.class,
			null
		);
		return getEntityInternal(entityType, SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER, primaryKey, evitaRequest, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> getEntity(@Nonnull Class<T> expectedType, int primaryKey, @Nonnull Scope[] scope, EntityContentRequire... require) throws EntityClassInvalidException {
		final String entityType = extractEntityTypeFromClass(expectedType, this.reflectionLookup)
			.orElseThrow(() -> new CollectionNotFoundException(expectedType));
		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityType),
				filterBy(
					scope(scope)
				),
				require(
					entityFetch(require)
				)
			),
			OffsetDateTime.now(),
			expectedType,
			entityType
		);
		return getEntityInternal(entityType, expectedType, this::createEntityProxy, primaryKey, evitaRequest, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> T enrichEntity(@Nonnull T partiallyLoadedEntity, EntityContentRequire... require) {
		assertActive();

		/* TOBEDONE https://github.com/FgForrest/evitaDB/issues/13 */
		final EntityContentRequire[] requirements = propagateOriginalLocales(partiallyLoadedEntity, require);
		final EntityReference entityReference = toEntityReference(partiallyLoadedEntity);
		final Class<?> expectedType = partiallyLoadedEntity instanceof SealedEntityProxy sealedEntityProxy ?
			sealedEntityProxy.getProxyClass() : partiallyLoadedEntity.getClass();
		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityReference.type()),
				require(
					entityFetch(requirements)
				)
			),
			OffsetDateTime.now(),
			expectedType,
			extractEntityTypeFromClass(expectedType, this.reflectionLookup)
				.orElse(null)
		);

		//noinspection unchecked
		return (T) getEntityInternal(
			entityReference.type(), expectedType, this::createEntityProxy, entityReference.primaryKey(), evitaRequest,
			requirements
		).orElseThrow(() -> new EntityAlreadyRemovedException(entityReference.type(), entityReference.primaryKey()));
	}

	@Nonnull
	@Override
	public <T extends Serializable> T enrichOrLimitEntity(@Nonnull T partiallyLoadedEntity, EntityContentRequire... require) {
		assertActive();

		/* TOBEDONE https://github.com/FgForrest/evitaDB/issues/13 */
		final EntityContentRequire[] requirements = propagateOriginalLocales(partiallyLoadedEntity, require);
		final EntityReference entityReference = toEntityReference(partiallyLoadedEntity);
		final Class<?> expectedType = partiallyLoadedEntity instanceof SealedEntityProxy sealedEntityProxy ?
			sealedEntityProxy.getProxyClass() : partiallyLoadedEntity.getClass();

		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityReference.type()),
				require(
					entityFetch(requirements)
				)
			),
			OffsetDateTime.now(),
			expectedType,
			extractEntityTypeFromClass(expectedType, this.reflectionLookup)
				.orElse(null)
		);

		//noinspection unchecked
		return (T) getEntityInternal(
			entityReference.type(), expectedType, this::createEntityProxy, entityReference.primaryKey(), evitaRequest,
			requirements
		).orElseThrow(() -> new EntityAlreadyRemovedException(entityReference.type(), entityReference.primaryKey()));
	}

	@Override
	public int updateCatalogSchema(@Nonnull LocalCatalogSchemaMutation... schemaMutation) throws SchemaAlteringException {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final List<GrpcLocalCatalogSchemaMutation> grpcSchemaMutations = Arrays.stream(schemaMutation)
				.map(DelegatingLocalCatalogSchemaMutationConverter.INSTANCE::convert)
				.toList();

			final GrpcUpdateCatalogSchemaRequest request = GrpcUpdateCatalogSchemaRequest.newBuilder()
				.addAllSchemaMutations(grpcSchemaMutations)
				.build();

			final GrpcUpdateCatalogSchemaResponse response = executeSchemaChange(
				evitaSessionService -> evitaSessionService.updateCatalogSchema(request)
			);

			return response.getVersion();
		});

	}

	@Nonnull
	@Override
	public SealedCatalogSchema updateAndFetchCatalogSchema(@Nonnull LocalCatalogSchemaMutation... schemaMutation) throws SchemaAlteringException {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final List<GrpcLocalCatalogSchemaMutation> grpcSchemaMutations = Arrays.stream(schemaMutation)
				.map(DelegatingLocalCatalogSchemaMutationConverter.INSTANCE::convert)
				.toList();

			final GrpcUpdateCatalogSchemaRequest request = GrpcUpdateCatalogSchemaRequest.newBuilder()
				.addAllSchemaMutations(grpcSchemaMutations)
				.build();

			final GrpcUpdateAndFetchCatalogSchemaResponse response = executeSchemaChange(
				evitaSessionService -> evitaSessionService.updateAndFetchCatalogSchema(request)
			);

			final CatalogSchema updatedCatalogSchema = CatalogSchemaConverter.convert(
				response.getCatalogSchema(), this.clientEntitySchemaAccessor
			);
			final SealedCatalogSchema updatedSchema = new ClientCatalogSchemaDecorator(updatedCatalogSchema, this.clientEntitySchemaAccessor);
			this.schemaCache.setLatestCatalogSchema(updatedCatalogSchema);
			return updatedSchema;
		});
	}

	@Override
	public int updateEntitySchema(@Nonnull ModifyEntitySchemaMutation schemaMutation) throws SchemaAlteringException {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcModifyEntitySchemaMutation grpcSchemaMutation = ModifyEntitySchemaMutationConverter.INSTANCE.convert(schemaMutation);
			final GrpcUpdateEntitySchemaRequest request = GrpcUpdateEntitySchemaRequest.newBuilder()
				.setSchemaMutation(grpcSchemaMutation)
				.build();
			final GrpcUpdateEntitySchemaResponse response = executeSchemaChange(
				evitaSessionService -> evitaSessionService.updateEntitySchema(request)
			);
			return response.getVersion();
		});
	}

	@Nonnull
	@Override
	public SealedEntitySchema updateAndFetchEntitySchema(@Nonnull ModifyEntitySchemaMutation schemaMutation) throws SchemaAlteringException {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcModifyEntitySchemaMutation grpcSchemaMutation = ModifyEntitySchemaMutationConverter.INSTANCE.convert(schemaMutation);
			final GrpcUpdateEntitySchemaRequest request = GrpcUpdateEntitySchemaRequest.newBuilder()
				.setSchemaMutation(grpcSchemaMutation)
				.build();

			final GrpcUpdateAndFetchEntitySchemaResponse response = executeSchemaChange(
				evitaSessionService -> evitaSessionService.updateAndFetchEntitySchema(request)
			);

			final EntitySchema updatedSchema = EntitySchemaConverter.convert(response.getEntitySchema());
			this.schemaCache.setLatestEntitySchema(updatedSchema);
			return new EntitySchemaDecorator(this::getCatalogSchema, updatedSchema);
		});

	}

	@Override
	public boolean deleteCollection(@Nonnull String entityType) {
		assertActive();
		return executeInTransactionIfPossible(
			evitaSessionContract -> {
				final GrpcDeleteCollectionResponse grpcResponse = executeSchemaChange(
					evitaSessionService ->
						evitaSessionService.deleteCollection(GrpcDeleteCollectionRequest.newBuilder()
							.setEntityType(entityType)
							.build()
						)
				);
				return grpcResponse.getDeleted();
			}
		);
	}

	@Override
	public boolean deleteCollection(@Nonnull Class<?> modelClass) throws EntityClassInvalidException {
		return deleteCollection(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Override
	public boolean renameCollection(@Nonnull String entityType, @Nonnull String newName) {
		assertActive();
		return executeInTransactionIfPossible(
			evitaSessionContract -> {
				final GrpcRenameCollectionResponse grpcResponse = executeSchemaChange(
					evitaSessionService ->
						evitaSessionService.renameCollection(
							GrpcRenameCollectionRequest.newBuilder()
								.setEntityType(entityType)
								.setNewName(newName)
								.build()
						)
				);
				return grpcResponse.getRenamed();
			}
		);
	}

	@Override
	public boolean replaceCollection(@Nonnull String entityTypeToBeReplaced, @Nonnull String entityTypeToBeReplacedWith) {
		assertActive();
		return executeInTransactionIfPossible(
			evitaSessionContract -> {
				final GrpcReplaceCollectionResponse grpcResponse = executeSchemaChange(
					evitaSessionService ->
						evitaSessionService.replaceCollection(
							GrpcReplaceCollectionRequest.newBuilder()
								.setEntityTypeToBeReplaced(entityTypeToBeReplaced)
								.setEntityTypeToBeReplacedWith(entityTypeToBeReplacedWith)
								.build()
						)
				);
				return grpcResponse.getReplaced();
			}
		);
	}

	@Override
	public int getEntityCollectionSize(@Nonnull String entityType) {
		assertActive();
		final GrpcEntityCollectionSizeResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.getEntityCollectionSize(
					GrpcEntityCollectionSizeRequest
						.newBuilder()
						.setEntityType(entityType)
						.build()
				)
		);
		return grpcResponse.getSize();
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity(@Nonnull String entityType) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				final EntitySchemaContract entitySchema;
				if (getCatalogSchema().getCatalogEvolutionMode().contains(CatalogEvolutionMode.ADDING_ENTITY_TYPES)) {
					entitySchema = getEntitySchema(entityType)
						.map(EntitySchemaContract.class::cast)
						.orElseGet(() -> EntitySchema._internalBuild(entityType));
				} else {
					entitySchema = getEntitySchemaOrThrowException(entityType);
				}
				return new InitialEntityBuilder(entitySchema, null);
			}
		);
	}

	@Nonnull
	@Override
	public <S extends Serializable> S createNewEntity(@Nonnull Class<S> expectedType) {
		assertActive();
		final EntityBuilder entityBuilder = createNewEntity(
			extractEntityTypeFromClass(expectedType, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(expectedType))
		);
		return this.proxyFactory.createEntityProxy(expectedType, entityBuilder, getEntitySchemaIndex());
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				final EntitySchemaContract entitySchema;
				if (getCatalogSchema().getCatalogEvolutionMode().contains(CatalogEvolutionMode.ADDING_ENTITY_TYPES)) {
					entitySchema = getEntitySchema(entityType)
						.map(EntitySchemaContract.class::cast)
						.orElseGet(() -> EntitySchema._internalBuild(entityType));
				} else {
					entitySchema = getEntitySchemaOrThrowException(entityType);
				}
				return new InitialEntityBuilder(entitySchema, primaryKey);
			}
		);
	}

	@Nonnull
	@Override
	public <S extends Serializable> S createNewEntity(@Nonnull Class<S> expectedType, int primaryKey) {
		assertActive();
		final EntityBuilder entityBuilder = createNewEntity(
			extractEntityTypeFromClass(expectedType, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(expectedType)),
			primaryKey
		);
		return this.proxyFactory.createEntityProxy(expectedType, entityBuilder, getEntitySchemaIndex());
	}

	@Nonnull
	@Override
	public <S extends Serializable> EntityReferenceContract upsertEntity(@Nonnull S customEntity) {
		if (customEntity instanceof SealedEntityProxy sealedEntityProxy) {
			return sealedEntityProxy.getEntityBuilderWithCallback(Propagation.SHALLOW)
				.map(entityMutation -> {
					final EntityReferenceContract entityReference = upsertEntity(entityMutation.builder());
					entityMutation.entityUpserted(entityReference, getEditorWriteOutcome());
					return entityReference;
				})
				.orElseGet(() -> {
					// no modification occurred, we can return the reference to the original entity
					// the `toInstance` method should be cost-free in this case, as no modifications occurred
					final EntityContract entity = sealedEntityProxy.entity();
					return new EntityReference(entity.getType(), entity.getPrimaryKeyOrThrowException());
				});
		} else if (
			customEntity instanceof InstanceEditor<?> ie && EntityContract.class.isAssignableFrom(ie.getContract())
		) {
			return ie.toMutation()
				.map(this::upsertEntity)
				.orElseGet(() -> {
					// no modification occurred, we can return the reference to the original entity
					// the `toInstance` method should be cost-free in this case, as no modifications occurred
					final EntityContract entity = (EntityContract) ie.toInstance();
					return new EntityReference(entity.getType(), Objects.requireNonNull(entity.getPrimaryKey()));
				});
		} else {
			throw new EvitaInvalidUsageException(
				"Method `upsertEntity` expects an instance of InstanceEditor, " +
					"yet the provided instance is of type `" + customEntity.getClass() + "` doesn't implement it!",
				"Invalid usage of method `upsertEntity`!"
			);
		}
	}

	/**
	 * Returns the outcome to hand over to a custom contract editor that this session has just stored.
	 *
	 * @return the outcome shared by all writes of this session, or null in warm-up, where writes are never rolled back
	 */
	@Nullable
	private EditorWriteOutcome getEditorWriteOutcome() {
		if (this.editorWriteOutcome == null && this.catalogState == CatalogState.ALIVE) {
			this.editorWriteOutcome = new EditorWriteOutcome();
		}
		return this.editorWriteOutcome;
	}

	/**
	 * Tells the custom contract editors stored by this session that their changes were not confirmed as committed.
	 */
	private void discardEditorWrites() {
		if (this.editorWriteOutcome != null) {
			this.editorWriteOutcome.discard();
		}
	}

	@Nonnull
	@Override
	public <S extends Serializable> List<EntityReferenceContract> upsertEntityDeeply(@Nonnull S customEntity) {
		if (customEntity instanceof SealedEntityReferenceProxy sealedEntityReferenceProxy) {
			return Stream.concat(
					// we need first to store the referenced entities (deep wise)
					sealedEntityReferenceProxy.getReferencedEntityBuildersWithCallback(Propagation.DEEP)
						.map(entityBuilderWithCallback -> {
							final EntityReferenceContract entityReference = upsertEntity(entityBuilderWithCallback.builder());
							entityBuilderWithCallback.entityUpserted(entityReference, getEditorWriteOutcome());
							return entityReference;
						}),
					// The group upsert can initialize the reference builder and set the group on it.
					Stream.of(sealedEntityReferenceProxy)
						.flatMap(proxy -> proxy.getReferenceBuilderForUpsert().stream())
						.map(it -> {
								final EntityClassifier entityClassifier = sealedEntityReferenceProxy.getEntityClassifier();
								final EntityUpsertMutation entityUpsertMutation = new EntityUpsertMutation(
									entityClassifier.getType(),
									entityClassifier.getPrimaryKey(),
									EntityExistence.MUST_EXIST,
									it.buildChangeSet().collect(Collectors.toList())
								);
								final EntityReferenceContract entityReference = this.upsertEntity(entityUpsertMutation);
								sealedEntityReferenceProxy.notifyBuilderUpserted(
									entityReference, getEditorWriteOutcome()
								);
								return entityReference;
							}
						)
				)
				.toList();
		} else if (customEntity instanceof SealedEntityProxy sealedEntityProxy) {
			return Stream.concat(
					// we need first to store the referenced entities (deep wise)
					sealedEntityProxy.getReferencedEntityBuildersWithCallback(Propagation.DEEP),
					// Collect the owner after the descendants link themselves, so group changes reach its mutation.
					Stream.of(sealedEntityProxy)
						.flatMap(proxy -> proxy.getEntityBuilderWithCallback(Propagation.DEEP).stream())
				)
				.map(entityBuilderWithCallback -> {
					final EntityReferenceContract entityReference = upsertEntity(entityBuilderWithCallback.builder());
					entityBuilderWithCallback.entityUpserted(entityReference, getEditorWriteOutcome());
					return entityReference;
				})
				.toList();
		} else if (customEntity instanceof InstanceEditor<?> ie) {
			return ie.toMutation()
				.map(this::upsertEntity)
				.map(List::of)
				.orElse(Collections.emptyList());
		} else {
			throw new EvitaInvalidUsageException(
				"Method `upsertEntity` expects an instance of InstanceEditor, " +
					"yet the provided instance is of type `" + customEntity.getClass() + "` doesn't implement it!",
				"Invalid usage of method `upsertEntity`!"
			);
		}
	}

	@Nonnull
	@Override
	public EntityReferenceContract upsertEntity(@Nonnull EntityMutation entityMutation) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcEntityMutation grpcEntityMutation = DelegatingEntityMutationConverter.INSTANCE.convert(entityMutation);
			final GrpcUpsertEntityResponse grpcResult = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.upsertEntity(
						GrpcUpsertEntityRequest.newBuilder()
							.setEntityMutation(grpcEntityMutation)
							.build()
					),
				GrpcUpsertEntityResponse::getSchemaChanged
			);
			if (grpcResult.hasEntityReferenceWithAssignedPrimaryKeys()) {
				final GrpcEntityReferenceWithAssignedPrimaryKeys grpcReference = grpcResult.getEntityReferenceWithAssignedPrimaryKeys();
				return new EntityReferenceWithAssignedPrimaryKeys(
					grpcReference.getEntityType(),
					grpcReference.getPrimaryKey(),
					grpcReference.getReassignedReferenceKeysList()
						.stream()
						.collect(
							Collectors.toMap(
								it -> new ComparableReferenceKey(
									new ReferenceKey(
										it.getReferenceName(),
										it.getPrimaryKey(),
										it.getOriginalInternalPrimaryKey()
									)
								),
								it -> new ReferenceKey(
									it.getReferenceName(),
									it.getPrimaryKey(),
									it.getReassignedInternalPrimaryKey()
								)
							)
						)
				);
			} else {
				final GrpcEntityReference grpcReference = grpcResult.getEntityReference();
				return new EntityReference(
					grpcReference.getEntityType(), grpcReference.getPrimaryKey()
				);
			}
		});
	}

	@Nonnull
	@Override
	public SealedEntity upsertAndFetchEntity(@Nonnull EntityBuilder entityBuilder, EntityContentRequire... require) {
		return entityBuilder.toMutation()
			.map(it -> upsertAndFetchEntity(it, require))
			.orElseGet(
				() -> getEntity(entityBuilder.getType(), Objects.requireNonNull(entityBuilder.getPrimaryKey()), require)
					.orElseThrow(() -> new EvitaInvalidUsageException("Entity `" + entityBuilder.getType() + "` with id `" + entityBuilder.getPrimaryKey() + "` doesn't exist!"))
			);
	}

	@Nonnull
	@Override
	public SealedEntity upsertAndFetchEntity(@Nonnull EntityMutation entityMutation, EntityContentRequire... require) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcEntityMutation grpcEntityMutation = DelegatingEntityMutationConverter.INSTANCE.convert(entityMutation);
			final StringWithParameters stringWithParameters =
				PrettyPrintingVisitor.toStringWithParameterExtraction(requireEntityBody(require));
			final GrpcUpsertEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.upsertEntity(
						GrpcUpsertEntityRequest
							.newBuilder()
							.setEntityMutation(grpcEntityMutation)
							.setRequire(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					),
				GrpcUpsertEntityResponse::getSchemaChanged
			);
			return EntityConverter.toEntity(
				entity -> this.schemaCache.getEntitySchemaOrThrowException(
					entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
				),
				new EvitaRequest(
					Query.query(
						collection(entityMutation.getEntityType()),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					SealedEntity.class,
					null
				),
				grpcResponse.getEntity(),
				SealedEntity.class,
				SEALED_ENTITY_TYPE_CONVERTER
			);
		});
	}

	@Override
	public boolean deleteEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcDeleteEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.deleteEntity(
						GrpcDeleteEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() || grpcResponse.hasEntityReference();
		});
	}

	@Override
	public boolean deleteEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return deleteEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> deleteEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return deleteEntityInternal(entityType, SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER, primaryKey, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> deleteEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return deleteEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, this::createEntityProxy, primaryKey, require
		);
	}

	@Override
	public int deleteEntityAndItsHierarchy(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcDeleteEntityAndItsHierarchyResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.deleteEntityAndItsHierarchy(
						GrpcDeleteEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.getDeletedEntities() > 0)
			);
			return grpcResponse.getDeletedEntities();
		});
	}

	@Nonnull
	@Override
	public DeletedHierarchy<SealedEntity> deleteEntityAndItsHierarchy(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return deleteEntityHierarchyInternal(entityType, SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER, primaryKey, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> DeletedHierarchy<T> deleteEntityAndItsHierarchy(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EvitaInvalidUsageException {
		return deleteEntityHierarchyInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, this::createEntityProxy, primaryKey, require
		);
	}

	@Override
	public int deleteEntities(@Nonnull Query query) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final StringWithParameters stringWithParameters = query.normalizeQuery().toStringWithParameterExtraction();
			final GrpcDeleteEntitiesResponse grpcResponse = executeWithBlockingEvitaSessionService(
				evitaSessionService ->
					evitaSessionService.deleteEntities(
						GrpcDeleteEntitiesRequest
							.newBuilder()
							.setQuery(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					)
			);
			return grpcResponse.getDeletedEntities();
		});
	}

	@Nonnull
	@Override
	public SealedEntity[] deleteSealedEntitiesAndReturnBodies(@Nonnull Query query) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EvitaRequest evitaRequest = new EvitaRequest(
				query,
				OffsetDateTime.now(),
				SealedEntity.class,
				null
			);
			final StringWithParameters stringWithParameters = query.normalizeQuery().toStringWithParameterExtraction();
			final GrpcDeleteEntitiesResponse grpcResponse = executeWithBlockingEvitaSessionService(
				evitaSessionService ->
					evitaSessionService.deleteEntities(
						GrpcDeleteEntitiesRequest
							.newBuilder()
							.setQuery(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					)
			);
			return grpcResponse.getDeletedEntityBodiesList()
				.stream()
				.map(
					it -> EntityConverter.toEntity(
						entity -> this.schemaCache.getEntitySchemaOrThrowException(
							entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
						),
						evitaRequest,
						it,
						SealedEntity.class,
						SEALED_ENTITY_TYPE_CONVERTER
					)
				)
				.toArray(SealedEntity[]::new);
		});
	}

	@Override
	public boolean archiveEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcArchiveEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.archiveEntity(
						GrpcArchiveEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() || grpcResponse.hasEntityReference();
		});
	}

	@Override
	public boolean archiveEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return archiveEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> archiveEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return archiveEntityInternal(entityType, SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER, primaryKey, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> archiveEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return archiveEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, this::createEntityProxy, primaryKey, require
		);
	}

	@Override
	public boolean restoreEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final GrpcRestoreEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.restoreEntity(
						GrpcRestoreEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() || grpcResponse.hasEntityReference();
		});
	}

	@Override
	public boolean restoreEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return restoreEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Nonnull
	@Override
	public Optional<SealedEntity> restoreEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return restoreEntityInternal(entityType, SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER, primaryKey, require);
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> restoreEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return restoreEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, this::createEntityProxy, primaryKey, require
		);
	}

	@Override
	public void applyMutation(@Nonnull EntityMutation mutation) throws InvalidMutationException {
		assertActive();
		executeInTransactionIfPossible(session -> {
			final GrpcEntityMutation grpcEntityMutation = DelegatingEntityMutationConverter.INSTANCE.convert(mutation);
			if (mutation instanceof EntityUpsertMutation) {
				// This RPC returns no schema change flag, and any upsert can evolve the schema.
				executeSchemaChange(evitaSessionService -> evitaSessionService.applyMutation(grpcEntityMutation));
			} else {
				executeWithBlockingEvitaSessionService(
					evitaSessionService -> evitaSessionService.applyMutation(grpcEntityMutation)
				);
			}
			return null;
		});
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getFirstCatalogVersionAfter(@Nullable OffsetDateTime moment) throws TemporalDataNotAvailableException {
		assertActive();
		final GrpcCatalogVersionAtResponse grpcResponse = executeWithBlockingEvitaSessionService(
			session -> {
				final GrpcCatalogVersionAtRequest.Builder builder = GrpcCatalogVersionAtRequest
					.newBuilder()
					.setTimeFlow(GrpcTimeFlow.AFTER);
				if (moment != null) {
					builder.setTheMoment(toGrpcOffsetDateTime(moment));
				}
				return session.getCatalogVersionAt(
					builder.build()
				);
			}
		);
		return new MaterializedVersionBlock(
			grpcResponse.getStartVersion(),
			grpcResponse.getEndVersion(),
			toOffsetDateTime(grpcResponse.getIntroducedAt())
		);
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getLastCatalogVersionBefore(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		assertActive();
		final GrpcCatalogVersionAtResponse grpcResponse = executeWithBlockingEvitaSessionService(
			session -> {
				final GrpcCatalogVersionAtRequest.Builder builder = GrpcCatalogVersionAtRequest
					.newBuilder()
					.setTimeFlow(GrpcTimeFlow.BEFORE);
				if (moment != null) {
					builder.setTheMoment(toGrpcOffsetDateTime(moment));
				}
				return session.getCatalogVersionAt(
					builder.build()
				);
			}
		);
		return new MaterializedVersionBlock(
			grpcResponse.getStartVersion(),
			grpcResponse.getEndVersion(),
			toOffsetDateTime(grpcResponse.getIntroducedAt())
		);
	}

	/**
	 * {@inheritDoc}
	 *
	 * If the stream is closed prematurely the server stream is cancelled and the server is notified about it.
	 *
	 * @param request request that specifies the criteria for the changes to be returned
	 */
	@Nonnull
	@Override
	public Stream<ChangeCatalogCapture> getMutationsHistoryReversed(@Nonnull ChangeCatalogCaptureRequest request) {
		assertActive();
		assertSameCatalogIncarnation(request);

		// Observer reference that needs to be used for closing the stream
		final MutationsStreamObserver streamObserver = new MutationsStreamObserver(this.streamingTimeout, this.catalogId);
		// Call reference is needed for cancelling stream on the server side
		final AtomicReference<ClientCall<?, ?>> callRef = new AtomicReference<>();

		executeWithStreamingEvitaSessionService(
			session -> {
				final ClientCall<GetMutationsHistoryRequest, GetMutationsHistoryResponse> call = session.getChannel().newCall(
					EvitaSessionServiceGrpc.getGetMutationsHistoryMethod(),
					session.getCallOptions()
				);
				callRef.set(call);

				ClientCalls.asyncServerStreamingCall(
					call,
					toGrpcChangeCaptureRequest(request),
					streamObserver
				);
				return null;
			}
		);

		// now we wrap the observer to a blocking split iterator that will read from it
		return StreamSupport.stream(
				new ChangeCatalogCaptureSpliterator(streamObserver),
				false
			)
			.onClose(() -> {
				// when stream is closed and the observer is not completed (hasn't received the end of the stream)
				// cancel the stream on the server side, and complete it locally
				if (streamObserver.isStillRunning()) {
					callRef.get().cancel("Stream closed by the client", null);
					streamObserver.onCompleted();
				}
			});
	}

	/**
	 * {@inheritDoc}
	 *
	 * If the stream is closed prematurely the server stream is cancelled and the server is notified about it.
	 *
	 * @param request request that specifies the criteria for the changes to be returned
	 */
	@Nonnull
	@Override
	public Stream<ChangeCatalogCapture> getMutationsHistoryForward(@Nonnull ChangeCatalogCaptureRequest request) {
		assertActive();
		assertSameCatalogIncarnation(request);

		// Observer reference that needs to be used for closing the stream
		final MutationsStreamObserver streamObserver = new MutationsStreamObserver(this.streamingTimeout, this.catalogId);
		// Call reference is needed for cancelling stream on the server side
		final AtomicReference<ClientCall<?, ?>> callRef = new AtomicReference<>();

		executeWithStreamingEvitaSessionService(
			session -> {
				final ClientCall<GetMutationsHistoryRequest, GetMutationsHistoryResponse> call = session.getChannel().newCall(
					EvitaSessionServiceGrpc.getGetMutationsHistoryForwardMethod(),
					session.getCallOptions()
				);
				callRef.set(call);

				ClientCalls.asyncServerStreamingCall(
					call,
					toGrpcChangeCaptureRequest(request),
					streamObserver
				);
				return null;
			}
		);

		// now we wrap the observer to a blocking split iterator that will read from it
		return StreamSupport.stream(
				new ChangeCatalogCaptureSpliterator(streamObserver),
				false
			)
			.onClose(() -> {
				// when stream is closed and the observer is not completed (hasn't received the end of the stream)
				// cancel the stream on the server side, and complete it locally
				if (streamObserver.isStillRunning()) {
					callRef.get().cancel("Stream closed by the client", null);
					streamObserver.onCompleted();
				}
			});
	}

	@Nonnull
	@Override
	public Task<?, FileForFetch> backupCatalog(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL
	) throws TemporalDataNotAvailableException {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final Duration timeout = this.streamingTimeout;
			final CompletableFuture<Task<?, FileForFetch>> taskFuture = new CompletableFuture<>();

			executeWithStreamingEvitaSessionService(
				evitaSessionService -> {
					final Builder builder = GrpcBackupCatalogRequest.newBuilder();
					ofNullable(pastMoment)
						.ifPresent(pm -> builder.setPastMoment(EvitaDataTypesConverter.toGrpcOffsetDateTime(pm)));
					ofNullable(catalogVersion)
						.ifPresent(cv -> builder.setCatalogVersion(Int64Value.newBuilder().setValue(cv).build()));

					evitaSessionService.backupCatalogWithProgress(
						builder.setIncludingWAL(includingWAL).build(),
						new BackupProgressObserver<>(
							taskFuture, timeout,
							GrpcBackupCatalogResponse::getTaskStatus
						)
					);
					return null;
				}
			);

			try {
				return taskFuture.get();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new EvitaClientServerCallException("Server call interrupted.", e);
			} catch (ExecutionException e) {
				final Throwable cause = e.getCause() != null ? e.getCause() : e;
				if (cause instanceof RuntimeException runtimeException) {
					throw runtimeException;
				}
				throw new GenericEvitaInternalError(
					"Backup catalog failed: " + cause.getMessage(), cause
				);
			}
		});
	}

	@Nonnull
	@Override
	public Task<?, FileForFetch> fullBackupCatalog() {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final Duration timeout = this.streamingTimeout;
			final CompletableFuture<Task<?, FileForFetch>> taskFuture = new CompletableFuture<>();

			executeWithStreamingEvitaSessionService(
				evitaSessionService -> {
					evitaSessionService.fullBackupCatalogWithProgress(
						Empty.newBuilder().build(),
						new BackupProgressObserver<>(
							taskFuture, timeout,
							GrpcFullBackupCatalogResponse::getTaskStatus
						)
					);
					return null;
				}
			);

			try {
				return taskFuture.get();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new EvitaClientServerCallException("Server call interrupted.", e);
			} catch (ExecutionException e) {
				final Throwable cause = e.getCause() != null ? e.getCause() : e;
				if (cause instanceof RuntimeException runtimeException) {
					throw runtimeException;
				}
				throw new GenericEvitaInternalError(
					"Full backup catalog failed: " + cause.getMessage(), cause
				);
			}
		});
	}

	@Nonnull
	@Override
	public Optional<UUID> getOpenedTransactionId() {
		assertActive();
		if (isTransactionNotFetched()) {
			createAndInitTransaction();
		}
		// the local object is closed by the call that created it, the transaction lives until the session is closed
		return ofNullable(this.transactionAccessor.get())
			.map(EvitaClientTransaction::getTransactionId);
	}

	@Override
	public boolean isRollbackOnly() {
		assertActive();
		final EvitaClientTransaction transaction = this.transactionAccessor.get();
		if (transaction == null) {
			return isTransactionNotFetched() && isDryRun();
		}
		if (!transaction.isRollbackOnly() && fetchTransaction().getRollbackOnly()) {
			transaction.setRollbackOnly();
		}
		return transaction.isRollbackOnly();
	}

	/**
	 * Reads the rollback decision for close without contacting the server.
	 *
	 * @return whether the driver already knows the transaction will roll back
	 */
	private boolean isLocallyRollbackOnly() {
		final EvitaClientTransaction transaction = this.transactionAccessor.get();
		return transaction == null ? isTransactionNotFetched() && isDryRun() : transaction.isRollbackOnly();
	}

	@Override
	public void setRollbackOnly() {
		assertActive();
		if (getOpenedTransactionId().isEmpty()) {
			throw new UnexpectedTransactionStateException("No transaction has been opened!");
		}
		final EvitaClientTransaction transaction = this.transactionAccessor.get();
		transaction.setRollbackOnly();
	}

	@Override
	public boolean isReadOnly() {
		return !this.sessionTraits.isReadWrite();
	}

	@Nonnull
	@Override
	public CommitBehavior getCommitBehavior() {
		return this.commitBehaviour;
	}

	@Override
	public boolean isDryRun() {
		return this.sessionTraits.isDryRun();
	}

	@Override
	public long getInactivityDurationInSeconds() {
		return (System.currentTimeMillis() - this.lastCall) / 1000;
	}

	/**
	 * This method is internal and is a special form of {@link #getCatalogSchema()} that can handle the situation when
	 * this particular session is already closed and opens a new temporary one for accessing the schemas on the server
	 * side when necessary.
	 *
	 * @param evita - reference to the {@link EvitaClient} instance that is used to open a new temporary session when necessary
	 * @return {@link SealedCatalogSchema} of the catalog targeted by this session
	 */
	@Nonnull
	public SealedCatalogSchema getCatalogSchema(@Nonnull EvitaClient evita) {
		assertActive();
		return this.schemaCache.getLatestCatalogSchema(
			() -> isActive() ?
				this.fetchCatalogSchema() :
				evita.queryCatalog(
					this.catalogName,
					session -> {
						return ((EvitaClientSession) session).fetchCatalogSchema();
					}
				),
			this.clientEntitySchemaAccessor
		);
	}

	/**
	 * Restores a typed rollback failure or an {@link InstanceTerminatedException} for a missing server session.
	 *
	 * @param failure the failure reported by the close RPC
	 * @return the restored exception or the original failure when no mapping applies
	 */
	@Nonnull
	private static Throwable mapCloseFailure(@Nonnull Throwable failure) {
		if (failure instanceof StatusRuntimeException status &&
			status.getStatus().getCode() == Status.Code.UNAUTHENTICATED) {
			return EvitaClient.transformStatusRuntimeException(status, () -> {});
		}
		final EvitaInvalidUsageException typedFailure = ErrorInfoConverter.toTypedException(failure);
		return typedFailure == null ? failure : typedFailure;
	}

	/**
	 * Reports the server-confirmed milestones to another progress record in milestone order.
	 *
	 * @param progress the record to complete for acknowledged milestones
	 */
	void copyConfirmedCommitMilestonesTo(@Nonnull CommitProgressRecord progress) {
		this.confirmedCommitMilestones.forEach(progress::complete);
	}

	/**
	 * Records a server acknowledgement before notifying callers. Reaching a milestone also establishes its
	 * predecessors, whose explicitly acknowledged versions take precedence.
	 *
	 * @param milestone the acknowledged milestone
	 * @param versions the versions reported by the server
	 */
	private void confirmCommitMilestone(@Nonnull CommitBehavior milestone, @Nonnull CommitVersions versions) {
		final Map<CommitBehavior, CommitVersions> confirmed = new EnumMap<>(CommitBehavior.class);
		confirmed.putAll(this.confirmedCommitMilestones);
		confirmed.put(milestone, versions);
		for (final CommitBehavior earlier : CommitBehavior.values()) {
			if (earlier == milestone) {
				break;
			}
			confirmed.putIfAbsent(earlier, versions);
		}
		this.confirmedCommitMilestones = confirmed;
	}

	/**
	 * Marks this session as closing and arranges local termination when its close completes.
	 *
	 * @return the future for the caller to complete, or the existing close future if the session is already closing
	 */
	@Nonnull
	public CompletableFuture<CommitVersions> closeInternally() {
		if (isActive()) {
			if (isDryRun() || isLocallyRollbackOnly()) {
				// the failure may reach the client before the response of the server does
				discardEditorWrites();
			}
			final CompletableFuture<CommitVersions> closeFuture = new CompletableFuture<>();
			// join both futures together and apply termination callback
			final CompletableFuture<CommitVersions> terminated = closeFuture.whenComplete((versions, throwable) -> {
				if (versions == null) {
					discardEditorWrites();
				}
				evictOutdatedSchemas(versions);
				// then apply termination callbacks
				ofNullable(this.onTerminationCallback)
					.ifPresent(it -> it.accept(this));
				if (throwable instanceof CancellationException cancellationException) {
					throw cancellationException;
				} else if (throwable instanceof TransactionException transactionException) {
					throw transactionException;
				} else if (throwable != null) {
					throw new TransactionException("Unexpected exception occurred while executing transaction!", throwable);
				}
			});
			// the closed future marks the session as inactive, callers may then ask for the public one
			this.publicCloseFuture = terminated.copy();
			this.closedFuture = terminated;
			return closeFuture;
		}
		return this.closedFuture;
	}

	/**
	 * Removes the shared schemas from the lookup of new sessions when the closed session has learnt that they are
	 * outdated, or cannot rule it out.
	 *
	 * @param versions versions reported by the server, or null when the session was closed without a commit
	 */
	private void evictOutdatedSchemas(@Nullable CommitVersions versions) {
		final boolean evict;
		if (versions == null) {
			// Changes made in warm-up can persist although the close fails and the schema version stays the same.
			// Outside of it a writer on a server without schema versions has fetched only into its own cache.
			evict = !isReadOnly() &&
				(!this.sharedSchemaCache.isUnversioned() || this.catalogState == CatalogState.WARMING_UP);
		} else if (this.sharedSchemaCache.isUnversioned() && !isReadOnly()) {
			// the server does not tell whether the writer has changed a schema
			evict = true;
		} else {
			evict = this.schemaCache != this.sharedSchemaCache ||
				this.sharedSchemaCache.isOlderThan(versions.catalogSchemaVersion());
		}
		if (evict) {
			this.evita.removeSchemaCache(
				this.sharedSchemaCache, versions == null ? null : versions.catalogSchemaVersion()
			);
		}
	}

	/**
	 * Marks this session as terminated without any server round-trip. Intended for cases
	 * where the server has already invalidated the session — e.g. the catalog was deleted,
	 * renamed, or replaced through this same `EvitaClient` — and only the local bookkeeping
	 * needs to catch up (fire `onTerminationCallback`, remove this session from
	 * `EvitaClient.activeSessions`, and flip `isActive()` to false so subsequent calls fail
	 * fast instead of attempting a round-trip that the server would reject).
	 *
	 * Idempotent: a session that is already closing is left alone.
	 */
	public void terminateLocally() {
		if (isActive()) {
			closeInternally().complete(null);
		}
	}

	/**
	 * Method executes lambda using specified timeout for the call ignoring the defaults specified
	 * in {@link EvitaClientConfiguration#timeout()}.
	 *
	 * @param lambda  logic to be executed
	 * @param timeout timeout value
	 * @param unit    time unit of the timeout
	 */
	@SuppressWarnings("unused")
	public void executeWithExtendedTimeout(@Nonnull Runnable lambda, long timeout, @Nonnull TimeUnit unit) {
		try {
			this.callTimeout.push(new Timeout(timeout, unit));
			lambda.run();
		} finally {
			this.callTimeout.pop();
		}
	}

	/**
	 * Method executes lambda using specified timeout for the call ignoring the defaults specified
	 * in {@link EvitaClientConfiguration#timeout()}.
	 *
	 * @param lambda  logic to be executed
	 * @param timeout timeout value
	 * @param unit    time unit of the timeout
	 * @param <T>     type of the result
	 * @return result of the lambda
	 */
	@SuppressWarnings("unused")
	public <T> T executeWithExtendedTimeout(@Nonnull Supplier<T> lambda, long timeout, @Nonnull TimeUnit unit) {
		try {
			this.callTimeout.push(new Timeout(timeout, unit));
			return lambda.get();
		} finally {
			this.callTimeout.pop();
		}
	}

	/**
	 * Delegates call to internal {@link #proxyFactory#createEntityProxy(Class, SealedEntity, Map)}.
	 *
	 * @param contract     contract of the entity to be created
	 * @param sealedEntity sealed entity to be used as a source of data
	 * @param <S>          type of the entity
	 * @return new instance of the entity proxy
	 */
	@Nonnull
	private <S> S createEntityProxy(@Nonnull Class<S> contract, @Nonnull SealedEntity sealedEntity) {
		return this.proxyFactory.createEntityProxy(contract, sealedEntity, getEntitySchemaIndex());
	}

	/**
	 * Returns map with current catalog {@link EntitySchemaContract entity schema} instances indexed by their
	 * {@link EntitySchemaContract#getName() name}.
	 *
	 * @return map with current catalog {@link EntitySchemaContract entity schema} instances
	 * @see EvitaEntitySchemaCache#getLatestEntitySchemaIndex(Supplier, Function, Supplier)
	 */
	@Nonnull
	private Map<String, EntitySchemaContract> getEntitySchemaIndex() {
		return this.schemaCache.getLatestEntitySchemaIndex(
			this::getAllEntityTypes,
			this::fetchEntitySchema,
			this::getCatalogSchema
		);
	}

	@Nonnull
	private <T> Optional<T> getEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull TypeConverter<T> typeConverter,
		int primaryKey,
		@Nonnull EvitaRequest evitaRequest,
		@Nullable RequireConstraint... require
	) {
		assertActive();

		final GrpcEntityRequest.Builder requestBuilder = GrpcEntityRequest
			.newBuilder()
			.setEntityType(entityType)
			.setPrimaryKey(primaryKey)
			.addAllScopes(
				evitaRequest.getScopes()
					.stream()
					.map(EvitaEnumConverter::toGrpcScope)
					.toList()
			);
		if (require != null) {
			final StringWithParameters stringWithParameters = PrettyPrintingVisitor.toStringWithParameterExtraction(require);
			requestBuilder
				.setRequire(stringWithParameters.query())
				.addAllPositionalQueryParams(
					stringWithParameters.parameters()
						.stream()
						.map(QueryConverter::convertQueryParam)
						.toList()
				);
		}

		final GrpcEntityResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.getEntity(
					requestBuilder.build()
				)
		);

		return grpcResponse.hasEntity() ?
			Optional.of(
				EntityConverter.toEntity(
					entity -> this.schemaCache.getEntitySchemaOrThrowException(
						entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
					),
					evitaRequest,
					grpcResponse.getEntity(),
					expectedType,
					typeConverter
				)
			) : Optional.empty();
	}

	@Nonnull
	private <S extends Serializable> List<S> queryListInternal(
		@Nonnull Query query,
		@Nonnull Class<S> expectedType,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull TypeConverter<S> typeConverter
	) {
		assertActive();
		final Query finalQuery = assertRequestMakesSenseAndEntityTypeIsPresent(query, expectedType, this.reflectionLookup);
		final StringWithParameters stringWithParameters = finalQuery.toStringWithParameterExtraction();
		final GrpcQueryListResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.queryList(
					GrpcQueryRequest.newBuilder()
						.setQuery(stringWithParameters.query())
						.addAllPositionalQueryParams(
							stringWithParameters.parameters()
								.stream()
								.map(QueryConverter::convertQueryParam)
								.toList()
						)
						.build()
				)
		);
		if (EntityReferenceContract.class.isAssignableFrom(expectedType)) {
			final List<GrpcEntityReference> entityReferencesList = grpcResponse.getEntityReferencesList();
			//noinspection unchecked
			return (List<S>) EntityConverter.toEntityReferences(entityReferencesList);
		} else {
			// convert to Sealed entities
			return EntityConverter.toEntities(
				grpcResponse.getSealedEntitiesList(),
				evitaRequest,
				(entityType, schemaVersion) -> this.schemaCache.getEntitySchemaOrThrowException(
					entityType, schemaVersion, this::fetchEntitySchema, this::getCatalogSchema
				),
				expectedType,
				typeConverter
			);
		}
	}

	/**
	 * Method that is called within the {@link EvitaClientSession} to apply the wanted logic on a channel retrieved
	 * from a channel pool.
	 *
	 * @param lambda function that holds a logic passed by the caller
	 * @param <T>    return type of the function
	 * @return result of the applied function
	 */
	@Nonnull
	private <T> T executeWithBlockingEvitaSessionService(
		@Nonnull AsyncCallFunction<EvitaSessionServiceFutureStub, ListenableFuture<T>> lambda
	) {
		final Timeout timeout = getCurrentTimeout();
		try {
			SessionIdHolder.setSessionId(getId().toString());
			final T result = Objects.requireNonNull(
					lambda
						.apply(
							this.evitaSessionServiceFutureStub.withDeadlineAfter(
								timeout.timeout(),
								timeout.timeoutUnit()
							)
						)
				).get(
					timeout.timeout(),
					timeout.timeoutUnit()
				);
			return Objects.requireNonNull(result);
		} catch (ExecutionException e) {
			final Throwable theException = e.getCause() == null ? e : e.getCause();
			if (EvitaClient.isTransportFailure(theException)) {
				// The connection died mid-call: the server-side invocation is orphaned and the outcome is
				// indeterminate for us. Mark the session dead locally (terminateLocally() completes the close
				// future without a server round-trip and flips isActive() to false) so the try-with-resources
				// close becomes a local no-op instead of racing the orphan with a remote close — the source of
				// the ConcurrentSessionAccessException cascade. The server's SessionKiller reaps the orphaned
				// session on inactivity.
				terminateLocally();
				throw new TransportException(
					"Connection to the evitaDB server was lost while executing a session call; the session has " +
						"been closed locally and the outcome of the call is indeterminate.",
					theException
				);
			}
			throw EvitaClient.transformException(
				theException,
				() -> {
					// close session and rethrow
					final CompletableFuture<CommitVersions> future = closeInternally();
					future.completeExceptionally(theException);
				}
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new EvitaClientServerCallException("Server call interrupted.", e);
		} catch (TimeoutException e) {
			throw new EvitaClientTimedOutException(
				timeout.timeout(), timeout.timeoutUnit()
			);
		} finally {
			SessionIdHolder.reset();
		}
	}

	/**
	 * Continues with an empty schema cache that belongs to this session only. Called after each call that could have
	 * changed a schema: what was fetched before may be outdated, and what is fetched from now on is not committed.
	 */
	private void resetSessionSchemaCache() {
		this.schemaCache = new EvitaEntitySchemaCache(this.catalogName, this.catalogId, null);
	}

	/**
	 * Runs a call that changes a schema.
	 *
	 * @param lambda call that changes a schema
	 * @param <T> response type
	 * @return the server response
	 */
	@Nonnull
	private <T> T executeSchemaChange(
		@Nonnull AsyncCallFunction<EvitaSessionServiceFutureStub, ListenableFuture<T>> lambda
	) {
		return executeSchemaChange(lambda, it -> true);
	}

	/**
	 * Runs a call that can change a schema and replaces the session's schema cache when it did, before the caller
	 * decodes the response. A call that fails replaces it too, because the server may have applied a part of it.
	 *
	 * @param lambda call that can change a schema
	 * @param schemaChanged tells from the response whether a schema may have changed
	 * @param <T> response type
	 * @return the server response
	 */
	@Nonnull
	private <T> T executeSchemaChange(
		@Nonnull AsyncCallFunction<EvitaSessionServiceFutureStub, ListenableFuture<T>> lambda,
		@Nonnull Predicate<T> schemaChanged
	) {
		T response = null;
		try {
			response = executeWithBlockingEvitaSessionService(lambda);
			return response;
		} finally {
			if (response == null || schemaChanged.test(response)) {
				resetSessionSchemaCache();
			}
		}
	}

	/**
	 * Removing, archiving or restoring an entity creates the collection when it does not exist. Such a call finds no
	 * entity, and this session cannot have the schema of the collection yet.
	 *
	 * @param entityType collection the call was made for
	 * @param entityFound whether the call found the entity
	 * @return whether the call may have created the collection
	 */
	private boolean mayHaveCreatedCollection(@Nonnull String entityType, boolean entityFound) {
		return !entityFound && !this.schemaCache.containsEntitySchema(entityType);
	}

	/**
	 * Retrieves the current {@link Timeout} for the call.
	 *
	 * @return the current Timeout for the call.
	 * @throws IllegalStateException if no timeout has been set for the current call.
	 */
	@Nonnull
	private Timeout getCurrentTimeout() {
		final Timeout timeout = this.callTimeout.peek();
		Assert.isPremiseValid(
			timeout != null,
			"No timeout has been set for the current call! There should be always a timeout present, this is a bug!"
		);
		return timeout;
	}

	/**
	 * Method that is called within the {@link EvitaClientSession} to apply the wanted logic on a channel retrieved
	 * from a channel pool. The per-call {@link Timeout} is deliberately not applied - streaming calls are bounded
	 * by the streaming deadline instead, which every received message restarts.
	 *
	 * @param lambda function that holds a logic passed by the caller
	 */
	@Nullable
	private <T> T executeWithStreamingEvitaSessionService(
		@Nonnull AsyncCallFunction<EvitaSessionServiceStub, T> lambda
	) {
		return executeWithStreamingEvitaSessionService(lambda, this.evitaSessionServiceStub);
	}

	/**
	 * Variant of {@link #executeWithStreamingEvitaSessionService(AsyncCallFunction)} that issues the call on
	 * the dedicated change data capture channel.
	 *
	 * The session id still travels in the gRPC metadata, so this remains a session-bound call - it simply
	 * takes a different connection. HTTP/2 orders frames only within a connection, so the ordering that the
	 * rest of the session relies on is supplied here by the acknowledgement gate described on
	 * {@link #registerChangeCatalogCapture(ChangeCatalogCaptureRequest)}.
	 *
	 * @param lambda function that holds a logic passed by the caller
	 */
	@Nullable
	private <T> T executeWithStreamingEvitaCdcSessionService(
		@Nonnull AsyncCallFunction<EvitaSessionServiceStub, T> lambda
	) {
		return executeWithStreamingEvitaSessionService(lambda, this.evita.sessionCaptureStub());
	}

	/**
	 * Applies the caller's logic on the given stub with the session id attached to the gRPC metadata and the
	 * streaming deadline applied, translating transport-level failures into the driver's exception family.
	 *
	 * @param lambda function that holds a logic passed by the caller
	 * @param stub   stub - and therefore channel - the call is issued on
	 */
	@Nullable
	private <T> T executeWithStreamingEvitaSessionService(
		@Nonnull AsyncCallFunction<EvitaSessionServiceStub, T> lambda,
		@Nonnull EvitaSessionServiceStub stub
	) {
		try {
			SessionIdHolder.setSessionId(getId().toString());
			return lambda.apply(stub.withDeadlineAfter(this.streamingTimeout));
		} catch (ExecutionException e) {
			final Throwable theException = e.getCause() == null ? e : e.getCause();
			if (EvitaClient.isTransportFailure(theException)) {
				// The connection died mid-call: the server-side invocation is orphaned and the outcome is
				// indeterminate for us. Mark the session dead locally (terminateLocally() completes the close
				// future without a server round-trip and flips isActive() to false) so the try-with-resources
				// close becomes a local no-op instead of racing the orphan with a remote close — the source of
				// the ConcurrentSessionAccessException cascade. The server's SessionKiller reaps the orphaned
				// session on inactivity.
				terminateLocally();
				throw new TransportException(
					"Connection to the evitaDB server was lost while executing a session call; the session has " +
						"been closed locally and the outcome of the call is indeterminate.",
					theException
				);
			}
			throw EvitaClient.transformException(
				theException,
				() -> {
					// close session and rethrow
					final CompletableFuture<CommitVersions> future = closeInternally();
					future.completeExceptionally(theException);
				}
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new EvitaClientServerCallException("Server call interrupted.", e);
		} catch (TimeoutException e) {
			throw new EvitaClientTimedOutException(this.streamingTimeout);
		} finally {
			SessionIdHolder.reset();
		}
	}

	@Nonnull
	private <S extends Serializable> Optional<S> queryOneInternal(
		@Nonnull Query query,
		@Nonnull Class<S> expectedType,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull TypeConverter<S> typeConverter
	) {
		assertActive();
		final Query finalQuery = assertRequestMakesSenseAndEntityTypeIsPresent(query, expectedType, this.reflectionLookup);
		final StringWithParameters stringWithParameters = finalQuery.toStringWithParameterExtraction();
		final GrpcQueryOneResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.queryOne(
					GrpcQueryRequest.newBuilder()
						.setQuery(stringWithParameters.query())
						.addAllPositionalQueryParams(
							stringWithParameters.parameters()
								.stream()
								.map(QueryConverter::convertQueryParam)
								.toList()
						)
						.build()
				)
		);
		if (EntityReferenceContract.class.isAssignableFrom(expectedType)) {
			if (!grpcResponse.hasEntityReference()) {
				return empty();
			}
			final GrpcEntityReference entityReference = grpcResponse.getEntityReference();
			//noinspection unchecked
			return (Optional<S>) of(new EntityReference(
				entityReference.getEntityType(),
				entityReference.getPrimaryKey()
			));
		} else {
			if (!grpcResponse.hasSealedEntity()) {
				return empty();
			}
			// convert to Sealed entity
			final GrpcSealedEntity sealedEntity = grpcResponse.getSealedEntity();
			return of(EntityConverter.toEntity(
				entity -> this.schemaCache.getEntitySchemaOrThrowException(
					entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
				),
				evitaRequest,
				sealedEntity,
				expectedType,
				typeConverter
			));
		}
	}

	@Nonnull
	private <T> Optional<T> deleteEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull TypeConverter<T> typeConverter,
		int primaryKey,
		@Nonnull EntityContentRequire[] require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final StringWithParameters stringWithParameters =
				PrettyPrintingVisitor.toStringWithParameterExtraction(requireEntityBody(require));
			final GrpcDeleteEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.deleteEntity(
						GrpcDeleteEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.setRequire(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() ?
				of(
					EntityConverter.toEntity(
						entity -> this.schemaCache.getEntitySchemaOrThrowException(
							entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
						),
						new EvitaRequest(
							Query.query(
								collection(entityType),
								require(
									entityFetch(require)
								)
							),
							OffsetDateTime.now(),
							expectedType,
							extractEntityTypeFromClass(expectedType, this.reflectionLookup)
								.orElse(null)
						),
						grpcResponse.getEntity(),
						expectedType,
						typeConverter
					)
				) : empty();
		});
	}

	@Nonnull
	private <T> Optional<T> archiveEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull TypeConverter<T> typeConverter,
		int primaryKey,
		@Nonnull EntityContentRequire[] require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final StringWithParameters stringWithParameters =
				PrettyPrintingVisitor.toStringWithParameterExtraction(requireEntityBody(require));
			final GrpcArchiveEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.archiveEntity(
						GrpcArchiveEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.setRequire(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() ?
				of(
					EntityConverter.toEntity(
						entity -> this.schemaCache.getEntitySchemaOrThrowException(
							entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
						),
						new EvitaRequest(
							Query.query(
								collection(entityType),
								require(
									entityFetch(require)
								)
							),
							OffsetDateTime.now(),
							expectedType,
							extractEntityTypeFromClass(expectedType, this.reflectionLookup)
								.orElse(null)
						),
						grpcResponse.getEntity(),
						expectedType,
						typeConverter
					)
				) : empty();
		});
	}

	@Nonnull
	private <T> Optional<T> restoreEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull TypeConverter<T> typeConverter,
		int primaryKey,
		@Nonnull EntityContentRequire[] require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final StringWithParameters stringWithParameters =
				PrettyPrintingVisitor.toStringWithParameterExtraction(requireEntityBody(require));
			final GrpcRestoreEntityResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.restoreEntity(
						GrpcRestoreEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.setRequire(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.hasEntity() || it.hasEntityReference())
			);
			return grpcResponse.hasEntity() ?
				of(
					EntityConverter.toEntity(
						entity -> this.schemaCache.getEntitySchemaOrThrowException(
							entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
						),
						new EvitaRequest(
							Query.query(
								collection(entityType),
								require(
									entityFetch(require)
								)
							),
							OffsetDateTime.now(),
							expectedType,
							extractEntityTypeFromClass(expectedType, this.reflectionLookup)
								.orElse(null)
						),
						grpcResponse.getEntity(),
						expectedType,
						typeConverter
					)
				) : empty();
		});
	}

	@Nonnull
	private <T> DeletedHierarchy<T> deleteEntityHierarchyInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull TypeConverter<T> typeConverter,
		int primaryKey,
		@Nonnull EntityContentRequire... require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final StringWithParameters stringWithParameters = PrettyPrintingVisitor.toStringWithParameterExtraction(require);
			final GrpcDeleteEntityAndItsHierarchyResponse grpcResponse = executeSchemaChange(
				evitaSessionService ->
					evitaSessionService.deleteEntityAndItsHierarchy(
						GrpcDeleteEntityRequest
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(Int32Value.newBuilder().setValue(primaryKey).build())
							.setRequire(stringWithParameters.query())
							.addAllPositionalQueryParams(
								stringWithParameters.parameters()
									.stream()
									.map(QueryConverter::convertQueryParam)
									.toList()
							)
							.build()
					),
				it -> mayHaveCreatedCollection(entityType, it.getDeletedEntities() > 0)
			);
			return new DeletedHierarchy<>(
				grpcResponse.getDeletedEntities(),
				grpcResponse.getDeletedEntityPrimaryKeysList().stream().mapToInt(Integer::intValue).toArray(),
				grpcResponse.hasDeletedRootEntity() ?
					EntityConverter.toEntity(
						entity -> this.schemaCache.getEntitySchemaOrThrowException(
							entity.getEntityType(), entity.getSchemaVersion(), this::fetchEntitySchema, this::getCatalogSchema
						),
						new EvitaRequest(
							Query.query(
								collection(entityType),
								require(
									entityFetch(require)
								)
							),
							OffsetDateTime.now(),
							expectedType,
							extractEntityTypeFromClass(expectedType, this.reflectionLookup)
								.orElse(null)
						),
						grpcResponse.getDeletedRootEntity(),
						expectedType,
						typeConverter
					) : null
			);
		});
	}

	@Nonnull
	private EvitaResponseExtraResult[] getEvitaResponseExtraResults(
		@Nonnull GrpcQueryResponse grpcResponse,
		@Nonnull EvitaRequest request
	) {
		return grpcResponse.hasExtraResults() ?
			ResponseConverter.toExtraResults(
				(sealedEntity) -> this.schemaCache.getEntitySchemaOrThrowException(
					sealedEntity.getEntityType(), sealedEntity.getSchemaVersion(),
					this::fetchEntitySchema, this::getCatalogSchema
				),
				request,
				grpcResponse.getExtraResults()
			) : new EvitaResponseExtraResult[0];
	}

	/**
	 * This internal method will physically call over the network and fetch actual {@link CatalogSchema}.
	 * The first response supplies the session's catalog version when it was omitted at session creation.
	 *
	 * @return the catalog schema seen by this session
	 */
	@Nonnull
	private CatalogSchema fetchCatalogSchema() {
		final GrpcCatalogSchemaResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.getCatalogSchema(
					GrpcGetCatalogSchemaRequest.newBuilder().build()
				)
		);
		if (this.catalogVersion == null) {
			this.catalogVersion = grpcResponse.getCatalogVersion();
		}
		return CatalogSchemaConverter.convert(
			grpcResponse.getCatalogSchema(), this.clientEntitySchemaAccessor
		);
	}

	/**
	 * This internal method will physically call over the network and fetch actual {@link EntitySchema}.
	 */
	@Nonnull
	private Optional<EntitySchema> fetchEntitySchema(@Nonnull String entityType) {
		final GrpcEntitySchemaResponse grpcResponse = executeWithBlockingEvitaSessionService(
			evitaSessionService ->
				evitaSessionService.getEntitySchema(
					GrpcEntitySchemaRequest
						.newBuilder()
						.setEntityType(entityType)
						.build()
				)
		);
		if (!grpcResponse.hasEntitySchema()) {
			return empty();
		}
		return of(EntitySchemaConverter.convert(grpcResponse.getEntitySchema()));
	}

	/**
	 * Verifies that the builder was opened from the schema of the catalog this session is bound to.
	 *
	 * @param catalogSchemaBuilder the builder with the changes to apply
	 * @throws EvitaInvalidUsageException when the builder targets another catalog
	 */
	private void assertTargetsThisCatalog(@Nonnull CatalogSchemaBuilder catalogSchemaBuilder) {
		isTrue(
			catalogSchemaBuilder.getName().equals(getCatalogName()),
			() -> "Schema builder targets `" + catalogSchemaBuilder.getName() + "` catalog, " +
				"but the session targets `" + getCatalogName() + "` catalog!"
		);
	}

	/**
	 * Verifies this instance is still active.
	 */
	private void assertActive() {
		if (isActive()) {
			this.lastCall = System.currentTimeMillis();
		} else {
			throw new InstanceTerminatedException("session");
		}
	}

	/**
	 * Tells whether the server has opened a transaction for this session that the driver has not asked for yet.
	 *
	 * @return true when the transaction exists only on the server so far
	 */
	private boolean isTransactionNotFetched() {
		return this.transactionAccessor.get() == null &&
			this.sessionTraits.isReadWrite() && getCatalogState() == CatalogState.ALIVE;
	}

	/**
	 * Initializes transaction reference.
	 *
	 * @return the transaction of this session
	 * @throws ReadOnlyException when opening a transaction in a read-only session
	 */
	@Nonnull
	private EvitaClientTransaction createAndInitTransaction() {
		isTrue(!isReadOnly(), ReadOnlyException::sessionReadOnly);
		if (getCatalogState() == CatalogState.WARMING_UP) {
			throw new TransactionNotSupportedException("Catalog " + getCatalogName() + " doesn't support transaction yet. Call `goLiveAndClose()` method first!");
		}

		final GrpcTransactionResponse grpcResponse = fetchTransaction();

		final EvitaClientTransaction tx = new EvitaClientTransaction(
			toUuid(grpcResponse.getTransactionId()),
			grpcResponse.getCatalogVersion()
		);

		this.transactionAccessor.getAndUpdate(transaction -> {
			isPremiseValid(transaction == null, "Transaction unexpectedly found!");
			if (grpcResponse.getRollbackOnly() || isDryRun()) {
				tx.setRollbackOnly();
			}
			return tx;
		});
		return tx;
	}

	/**
	 * Fetches the transaction ID and rollback status of this session.
	 *
	 * @return the server's view of the transaction
	 */
	@Nonnull
	private GrpcTransactionResponse fetchTransaction() {
		return executeWithBlockingEvitaSessionService(
			evitaSessionService -> evitaSessionService.getTransactionId(Empty.getDefaultInstance())
		);
	}

	/**
	 * Executes the logic in the session's transaction when the catalog supports transactions.
	 *
	 * @param logic logic to execute in this session
	 * @param <T> type of the logic's result
	 * @return the result of the logic
	 * @throws ReadOnlyException if the call requires a transaction and the session is read-only
	 */
	private <T> T executeInTransactionIfPossible(@Nonnull Function<EvitaSessionContract, T> logic) {
		if (this.transactionAccessor.get() == null && getCatalogState() == CatalogState.ALIVE) {
			//noinspection unused
			try (final EvitaClientTransaction newTransaction = createAndInitTransaction()) {
				increaseNestLevel();
				try {
					return logic.apply(this);
				} catch (Throwable ex) {
					markRollbackOnlyIfRootLevel();
					throw ex;
				} finally {
					decreaseNestLevel();
				}
			}
		} else {
			// the transaction might already exist
			increaseNestLevel();
			try {
				return logic.apply(this);
			} catch (Throwable ex) {
				markRollbackOnlyIfRootLevel();
				throw ex;
			} finally {
				decreaseNestLevel();
			}
		}
	}

	/**
	 * Marks the current transaction rollback-only, but only when the failing call is the root-level frame — i.e. an
	 * exception escaped the outermost `updateCatalog` / {@link #execute(Function)} block uncaught. Nested per-operation
	 * failures (which the caller is expected to catch) must not poison the transaction, mirroring the embedded session
	 * so that a single caught mutation exception doesn't discard the surrounding transaction.
	 */
	private void markRollbackOnlyIfRootLevel() {
		if (isRootLevelExecution()) {
			ofNullable(this.transactionAccessor.get())
				.ifPresent(EvitaClientTransaction::setRollbackOnly);
		}
	}

	/**
	 * Returns true when the current execution is at the outermost (root) transaction frame.
	 *
	 * @return true if this is the root-level execution
	 */
	private boolean isRootLevelExecution() {
		return this.nestLevel == 1;
	}

	/**
	 * Increases the nesting level of session calls and returns the previous value.
	 *
	 * @return the nesting level before the increment
	 */
	private int increaseNestLevel() {
		return this.nestLevel++;
	}

	/**
	 * Decreases the nesting level of session calls and returns the previous value.
	 *
	 * @return the nesting level before the decrement
	 */
	private int decreaseNestLevel() {
		return this.nestLevel--;
	}

	/**
	 * Executes the passed logic within the root-level transaction frame of this session. This is the client-side
	 * counterpart of the embedded `session.execute(...)` block: it establishes the unit of atomicity so that
	 * individual operations invoked inside `logic` run nested and a single caught failure does not discard the
	 * surrounding transaction. It is used by `EvitaClient.updateCatalog(...)` to run the client-supplied updater.
	 *
	 * @param logic the logic to execute, must not be null
	 * @param <T>   the type of the result
	 * @return the result of the logic
	 */
	public <T> T execute(@Nonnull Function<EvitaSessionContract, T> logic) {
		return executeInTransactionIfPossible(logic);
	}

	/**
	 * Executes the passed logic within the root-level transaction frame of this session. This is the client-side
	 * counterpart of the embedded `session.execute(...)` block (see {@link #execute(Function)}).
	 *
	 * @param logic the logic to execute, must not be null
	 */
	public void execute(@Nonnull Consumer<EvitaSessionContract> logic) {
		executeInTransactionIfPossible(
			session -> {
				logic.accept(session);
				return null;
			}
		);
	}

	/**
	 * Verifies that the resume position of a history request was recorded on the catalog incarnation this session
	 * is bound to. A server that knows the identity checks it too, but a server that predates it ignores the field
	 * and would stream an unrelated version sequence - or, for a version the new incarnation has not reached, an
	 * empty one - with nothing telling the caller why. History reads have no acknowledgement that would reveal
	 * which kind of server answers, so the check runs here for every server; on a newer one it merely comes first.
	 *
	 * @param request the history request whose position is checked
	 * @throws ChangeCaptureResumePositionInvalidException when the request expects another incarnation
	 */
	private void assertSameCatalogIncarnation(@Nonnull ChangeCatalogCaptureRequest request) {
		final UUID expectedCatalogId = request.catalogId();
		if (expectedCatalogId != null && !expectedCatalogId.equals(this.catalogId)) {
			throw new ChangeCaptureResumePositionInvalidException(
				Reason.DIFFERENT_INCARNATION,
				this.catalogId,
				getCatalogVersion(),
				// the client cannot tell how far back the server retains the history, and a guess would mislead
				// a consumer reading it as the retention floor
				null,
				expectedCatalogId,
				request.sinceVersion(),
				request.sinceIndex()
			);
		}
	}

	/**
	 * Stream observer that stores the values returned by the server into the underlying queue. The observer cancels
	 * the transmission when closed.
	 */
	@RequiredArgsConstructor
	private static class MutationsStreamObserver implements StreamObserver<GetMutationsHistoryResponse> {
		/**
		 * Duration to extend the response timeout for each received message.
		 * This helps keep the streaming connection alive as long as messages are being received.
		 */
		private final Duration streamingTimeout;
		/**
		 * Identity of the catalog incarnation of the session the history is read in - the incarnation every
		 * streamed capture belongs to, since the server streams the history of the session's catalog. The captures
		 * are stamped with it, the wire does not carry it.
		 */
		private final UUID catalogId;
		/**
		 * Queue that holds the values returned by the server.
		 */
		private final BlockingQueue<StreamValueWrapper<ChangeCatalogCapture>> queue = new LinkedBlockingQueue<>();
		/**
		 * Flag that signals the stream has been cancelled or completed.
		 */
		private final AtomicBoolean completed = new AtomicBoolean(false);

		@Override
		public void onNext(GetMutationsHistoryResponse getMutationsHistoryResponse) {
			// if we were canceled signalize it to the server side
			if (this.completed.get()) {
				throw new CancellationException("Stream has been completed!");
			}
			// Convert the response and add to the queue
			getMutationsHistoryResponse.getChangeCaptureList()
				.stream()
				.map(capture -> ChangeCaptureConverter.toChangeCatalogCapture(capture, this.catalogId))
				.forEach(it -> this.queue.add(new StreamValueWrapper<>(it)));

			// restart the response deadline from now so a silent stream unblocks the caller
			// within `streamingTimeout` of the last event, regardless of how many have arrived
			ClientRequestContext.current().setResponseTimeout(TimeoutMode.SET_FROM_NOW, this.streamingTimeout);
		}

		@Override
		public void onError(Throwable throwable) {
			this.queue.add(new StreamValueWrapper<>(throwable));
		}

		@Override
		public void onCompleted() {
			this.queue.add(StreamValueWrapper.streamCompleted());
			this.completed.set(true);
		}

		/**
		 * Blocks the current thread until the next mutation is available.
		 *
		 * A server error that describes a recognised evitaDB exception - a refused resume position, history no
		 * longer retained - is rethrown as that exception, rebuilt from the error details, so that the consumer can
		 * catch it the same way as with an embedded evitaDB; any other failure is wrapped as before.
		 *
		 * @return next mutation or empty if the stream has been completed
		 * @throws EvitaInvalidUsageException when the server terminated the stream with a recognised exception
		 * @throws EvitaClientServerCallException when the reading thread is interrupted
		 * @throws GenericEvitaInternalError  when the stream failed for any other reason
		 */
		@Nonnull
		public Optional<ChangeCatalogCapture> take() {
			try {
				final StreamValueWrapper<ChangeCatalogCapture> valueWrapper = this.queue.take();
				if (valueWrapper.completed()) {
					// nothing follows the end of the stream - keep it for a consumer that asks once more
					this.queue.add(valueWrapper);
					if (valueWrapper.error() != null) {
						final EvitaInvalidUsageException typedError =
							ErrorInfoConverter.toTypedException(valueWrapper.error());
						if (typedError != null) {
							throw typedError;
						}
						throw new GenericEvitaInternalError(
							"Error while retrieving a mutation stream.",
							valueWrapper.error()
						);
					}
					return Optional.empty();
				} else {
					return Optional.ofNullable(valueWrapper.value());
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new EvitaClientServerCallException("Server call interrupted.", e);
			}
		}

		/**
		 * Returns true if the stream is still running.
		 *
		 * @return true if the stream is still running
		 */
		public boolean isStillRunning() {
			return !this.completed.get();
		}
	}

	/**
	 * Spliterator that captures the {@link ChangeCatalogCapture} instances from the {@link MutationsStreamObserver}
	 * in a blocking fashion.
	 */
	private static class ChangeCatalogCaptureSpliterator
		extends Spliterators.AbstractSpliterator<ChangeCatalogCapture> {
		/**
		 * Observer that receives the data from the server.
		 */
		private final MutationsStreamObserver mutationsStreamObserver;

		public ChangeCatalogCaptureSpliterator(@Nonnull MutationsStreamObserver mutationsStreamObserver) {
			super(Long.MAX_VALUE, Spliterator.ORDERED);
			this.mutationsStreamObserver = mutationsStreamObserver;
		}

		@Override
		public boolean tryAdvance(Consumer<? super ChangeCatalogCapture> action) {
			// this will block until next mutation is available
			final Optional<ChangeCatalogCapture> capture = this.mutationsStreamObserver.take();
			if (capture.isEmpty()) {
				// if the capture is empty, the stream has been depleted or closed
				return false;
			} else {
				// otherwise, pass the capture to the action
				action.accept(capture.get());
				return true;
			}
		}

	}

	/**
	 * Simple wrapper class that allows to pass capture value, or signalize end of stream with possible error returned
	 * byt the server.
	 *
	 * @param value     value returned by the server
	 * @param error     error returned by the server
	 * @param completed flag that signals the end of the stream
	 */
	public record StreamValueWrapper<T>(
		@Nullable T value,
		@Nullable Throwable error,
		boolean completed
	) {
		public static <T> StreamValueWrapper<T> streamCompleted() {
			return new StreamValueWrapper<>(null, null, true);
		}

		public StreamValueWrapper(@Nullable T value) {
			this(value, null, false);
		}

		public StreamValueWrapper(@Nullable Throwable error) {
			this(null, error, true);
		}

	}

	/**
	 * Stream observer for backup progress updates. On the first received message, it creates
	 * a {@link ClientTask} and completes the task future so the calling method can return.
	 * Subsequent messages update the task status. Re-arms the client timeout to a fresh
	 * per-message deadline with each message received.
	 *
	 * @param <R> the gRPC response type (e.g. {@link GrpcBackupCatalogResponse})
	 */
	@RequiredArgsConstructor
	private class BackupProgressObserver<R> implements StreamObserver<R> {
		/**
		 * Future that is completed with the task once the first streamed message arrives.
		 */
		@Nonnull
		private final CompletableFuture<Task<?, FileForFetch>> taskFuture;
		/**
		 * Duration to re-arm the response timeout to (from now) for each received message.
		 */
		@Nonnull
		private final Duration timeout;
		/**
		 * Function to extract the {@link GrpcTaskStatus} from the gRPC response.
		 */
		@Nonnull
		private final Function<R, GrpcTaskStatus> taskStatusExtractor;
		/**
		 * Reference to the client task, initialized on first message.
		 */
		private ClientTask<?, FileForFetch> clientTask;

		@Override
		public void onNext(R response) {
			final GrpcTaskStatus grpcTaskStatus = this.taskStatusExtractor.apply(response);
			if (this.clientTask == null) {
				// first message - create the task and unblock the caller
				//noinspection unchecked
				this.clientTask = (ClientTask<?, FileForFetch>) EvitaClientSession.this.management.createTask(
					toTaskStatus(grpcTaskStatus)
				);
				this.taskFuture.complete(this.clientTask);
			} else {
				// subsequent messages - update task status
				this.clientTask.updateStatus(toTaskStatus(grpcTaskStatus));
			}

			// re-arm to a fresh per-message deadline with each message received
			ClientRequestContext.current().setResponseTimeout(TimeoutMode.SET_FROM_NOW, this.timeout);
		}

		@Override
		public void onError(Throwable throwable) {
			if (!this.taskFuture.isDone()) {
				this.taskFuture.completeExceptionally(throwable);
			}
		}

		@Override
		public void onCompleted() {
			// no-op: task is already updated to final state via onNext
		}
	}

	/**
	 * Internal class that provides access to the {@link EntitySchemaContract} instances for the client session.
	 */
	private class ClientEntitySchemaAccessor implements EntitySchemaProvider {
		@Nonnull
		@Override
		public Collection<EntitySchemaContract> getEntitySchemas() {
			return (
				isActive() ?
					EvitaClientSession.this.getAllEntityTypes() :
					EvitaClientSession.this.evita.queryCatalog(
						EvitaClientSession.this.catalogName,
						EvitaSessionContract::getAllEntityTypes
					)
			).stream()
				.map(this::getEntitySchema)
				.filter(Optional::isPresent)
				.map(Optional::get)
				.collect(Collectors.toList());
		}

		@Nonnull
		@Override
		public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
			return (
				isActive() ?
					EvitaClientSession.this.getEntitySchema(entityType) :
					EvitaClientSession.this.evita.queryCatalog(
						EvitaClientSession.this.catalogName,
						session -> {
							return session.getEntitySchema(entityType);
						}
					)
			).map(EntitySchemaContract.class::cast);
		}
	}
}
