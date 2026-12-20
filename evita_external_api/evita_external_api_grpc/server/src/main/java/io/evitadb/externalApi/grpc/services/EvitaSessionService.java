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

package io.evitadb.externalApi.grpc.services;

import com.google.protobuf.Empty;
import com.google.protobuf.GeneratedMessageV3;
import com.linecorp.armeria.common.ContextAwareEventLoop;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.CatalogState;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.HeadConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.head.Head;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.visitor.FinderVisitor;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRecords;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.DeletedHierarchy;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithAssignedPrimaryKeys;
import io.evitadb.api.requestResponse.mutation.StreamDirection;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.task.Task;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.CancellableRunnable;
import io.evitadb.core.executor.ObservableExecutorServiceWithCancellationSupport;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.StripList;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.builders.query.extraResults.GrpcExtraResultsBuilder;
import io.evitadb.externalApi.grpc.constants.GrpcHeaders;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.GrpcEntitySchemaResponse.Builder;
import io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter;
import io.evitadb.externalApi.grpc.requestResponse.cdc.ChangeCaptureConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.mutation.DelegatingEntityMutationConverter;
import io.evitadb.externalApi.grpc.requestResponse.data.mutation.DelegatingLocalMutationConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.EntitySchemaConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.mutation.DelegatingLocalCatalogSchemaMutationConverter;
import io.evitadb.externalApi.grpc.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutationConverter;
import io.evitadb.externalApi.grpc.services.converter.WriteAheadLogVersionDescriptorConverter;
import io.evitadb.externalApi.grpc.services.interceptors.GlobalExceptionHandlerInterceptor;
import io.evitadb.externalApi.grpc.services.interceptors.ServerSessionInterceptor;
import io.evitadb.externalApi.grpc.services.subscriber.ChangeCatalogCaptureSubscriber;
import io.evitadb.externalApi.grpc.utils.GrpcOutboundGate;
import io.evitadb.externalApi.utils.RequestTimeoutUtil;
import io.evitadb.externalApi.grpc.utils.QueryUtil;
import io.evitadb.externalApi.grpc.utils.QueryWithParameters;
import io.evitadb.externalApi.http.CancellationSupport;
import io.evitadb.externalApi.trace.ExternalApiTracingContextProvider;
import io.evitadb.externalApi.utils.ExternalApiTracingContext;
import io.evitadb.function.QuadriConsumer;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.UUIDUtil;
import io.grpc.Context;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.head;
import static io.evitadb.api.query.QueryConstraints.label;
import static io.evitadb.externalApi.grpc.constants.GrpcHeaders.SESSION_ID_HEADER;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.*;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.toCommitBehavior;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.toGrpcCatalogState;
import static io.evitadb.externalApi.grpc.requestResponse.schema.CatalogSchemaConverter.convert;
import static io.evitadb.externalApi.grpc.services.interceptors.ServerSessionInterceptor.METADATA;
import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;

/**
 * This service contains methods that could be called by gRPC clients on {@link GrpcEvitaSessionAPI}.
 *
 * @author Tomáš Pozler, 2022
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 * @author Jan Novotný, FG Forrest a.s. (c) 2024
 */
@Slf4j
public class EvitaSessionService extends EvitaSessionServiceGrpc.EvitaSessionServiceImplBase {

	private static final String GRPC_SOURCE_TYPE_LABEL_VALUE = "gRPC";

	/**
	 * Instance of Evita upon which will be executed service calls
	 */
	@Nonnull private final Evita evita;
	/**
	 * Tracing context for the gRPC calls.
	 */
	@Nonnull private final ExternalApiTracingContext<Metadata> tracingContext;
	/**
	 * Flag indicating whether source queries should be tracked.
	 */
	private final boolean trackSourceQueries;

	/**
	 * Executes entire lambda function within the scope of a tracing context.
	 *
	 * The task is cancelled when Armeria cancels the request, which interrupts its thread if it is running. Any
	 * exception the lambda throws - including a checked `InterruptedException` from a woven interruption check - is
	 * classified with the request context captured here and sent to `responseObserver`, so that the interrupt of a
	 * cancelled request is reported as a cancellation rather than as an internal error.
	 *
	 * @param lambda           lambda function to be executed with the session of the current call
	 * @param executor         executor service to be used as a carrier for a lambda function
	 * @param responseObserver observer the lambda's failure is sent to
	 * @param context          tracing context to be used
	 */
	static void executeWithClientContext(
		@Nonnull Consumer<EvitaInternalSessionContract> lambda,
		@Nonnull ObservableExecutorServiceWithCancellationSupport executor,
		@Nonnull StreamObserver<?> responseObserver,
		@Nonnull ExternalApiTracingContext<Metadata> context
	) {
		// Retrieve the deadline from the context
		final ServiceRequestContext ctx = ServiceRequestContext.current();
		final Metadata metadata = METADATA.get();
		final String methodName = GrpcHeaders.getGrpcTraceTaskNameWithMethodName(metadata);
		final EvitaInternalSessionContract session = ServerSessionInterceptor.SESSION.get();
		final Context grpcContext = Context.current();
		final CancellableRunnable task = executor.createTask(
			methodName,
			() -> {
				try {
					grpcContext.run(
						() -> context.executeWithinBlock(
							methodName,
							metadata,
							() -> lambda.accept(session)
						)
					);
				} catch (Exception exception) {
					// Woven interruption checks can throw a checked InterruptedException.
					GlobalExceptionHandlerInterceptor.sendErrorToClient(ctx, exception, responseObserver);
				}
			}
		);
		CancellationSupport.wireCancellation(ctx, task);
		executor.execute(task);
	}

	/**
	 * Internal method used to query catalog expecting only one record returned by calling
	 * {@link EvitaSessionContract#queryOne(Query, Class)}.
	 *
	 * @param session          session on which the query will be executed
	 * @param query            query to be executed
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	private static void queryOneInternal(
		@Nonnull StreamObserver<GrpcQueryOneResponse> responseObserver,
		@Nonnull EvitaInternalSessionContract session,
		@Nullable Query query,
		@Nullable Label... additionalLabels
	) {
		if (query != null) {
			final EvitaRequest evitaRequest = new EvitaRequest(
				normalizeQueryWithAddingLabel(query, additionalLabels),
				OffsetDateTime.now(),
				EntityClassifier.class,
				null
			);

			final GrpcQueryOneResponse.Builder responseBuilder = GrpcQueryOneResponse.newBuilder();
			session.queryOne(evitaRequest)
				.ifPresent(responseEntity -> {
					if (responseEntity instanceof final EntityReference entityReference) {
						responseBuilder.setEntityReference(
							GrpcEntityReference
								.newBuilder()
								.setEntityType(entityReference.getType())
								.setPrimaryKey(entityReference.getPrimaryKey())
								.build());
					} else if (responseEntity instanceof final SealedEntity sealedEntity) {
						responseBuilder.setSealedEntity(
							EntityConverter.toGrpcSealedEntity(
								sealedEntity
							)
						);
					} else {
						throw new GenericEvitaInternalError(
							"Unsupported entity class `" + responseEntity.getClass().getName() + "`.");
					}
				});
			responseObserver.onNext(responseBuilder.build());
		}
		responseObserver.onCompleted();
	}

	/**
	 * Internal method used to query catalog expecting list of records returned by
	 * calling {@link EvitaSessionContract#queryList(Query, Class)}.
	 *
	 * @param session          session on which the query will be executed
	 * @param query            query to be executed
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	private static void queryListInternal(
		@Nonnull StreamObserver<GrpcQueryListResponse> responseObserver,
		@Nonnull EvitaInternalSessionContract session,
		@Nullable Query query,
		@Nullable Label... additionalLabels
	) {
		if (query != null) {
			final EvitaRequest evitaRequest = new EvitaRequest(
				normalizeQueryWithAddingLabel(query, additionalLabels),
				OffsetDateTime.now(),
				EntityClassifier.class,
				null
			);
			final List<EntityClassifier> responseEntities = session.queryList(evitaRequest);
			final GrpcQueryListResponse.Builder responseBuilder = GrpcQueryListResponse.newBuilder();
			final EntityFetch entityFetchRequirement = evitaRequest.getEntityRequirement();
			if (entityFetchRequirement != null) {
				responseEntities.forEach(
					entity -> responseBuilder.addSealedEntities(
						EntityConverter.toGrpcSealedEntity(
							(SealedEntity) entity
						)
					)
				);
			} else {
				responseEntities.forEach(e -> responseBuilder
					.addEntityReferences(
						GrpcEntityReference
							.newBuilder()
							.setEntityType(e.getType())
							.setPrimaryKey(((EntityReference) e).getPrimaryKey())
							.build()
					)
				);
			}

			responseObserver.onNext(responseBuilder.build());
		}
		responseObserver.onCompleted();
	}

	/**
	 * Internal method used to query catalog calling {@link EvitaSessionContract#query(Query, Class)}.
	 *
	 * @param session          session on which the query will be executed
	 * @param query            query to be executed
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	private static void queryInternal(
		@Nonnull StreamObserver<GrpcQueryResponse> responseObserver,
		@Nonnull EvitaInternalSessionContract session,
		@Nullable Query query,
		@Nullable Label... additionalLabels
	) {
		if (query != null) {
			final EvitaRequest evitaRequest = new EvitaRequest(
				normalizeQueryWithAddingLabel(query, additionalLabels),
				OffsetDateTime.now(),
				EntityClassifier.class,
				null
			);

			final EvitaResponse<EntityClassifier> evitaResponse = session.query(evitaRequest);
			final GrpcQueryResponse.Builder entityBuilder = GrpcQueryResponse.newBuilder();
			final DataChunk<EntityClassifier> recordPage = evitaResponse.getRecordPage();
			final GrpcDataChunk.Builder dataChunkBuilder = GrpcDataChunk
				.newBuilder()
				.setTotalRecordCount(evitaResponse.getTotalRecordCount())
				.setIsFirst(recordPage.isFirst())
				.setIsLast(recordPage.isLast())
				.setHasPrevious(recordPage.hasPrevious())
				.setHasNext(recordPage.hasNext())
				.setIsSinglePage(recordPage.isSinglePage())
				.setIsEmpty(recordPage.isEmpty());

			if (recordPage instanceof PaginatedList<?> paginatedList) {
				dataChunkBuilder
					.getPaginatedListBuilder()
					.setPageNumber(paginatedList.getPageNumber())
					.setPageSize(paginatedList.getPageSize())
					.setLastPageNumber(paginatedList.getLastPageNumber());
			} else if (recordPage instanceof StripList<?> stripList) {
				dataChunkBuilder
					.getStripListBuilder()
					.setOffset(stripList.getOffset())
					.setLimit(stripList.getLimit());
			}

			entityBuilder.setExtraResults(
				GrpcExtraResultsBuilder.buildExtraResults(evitaResponse)
			);

			final EntityFetch entityRequirement = evitaRequest.getEntityRequirement();
			if (entityRequirement != null) {
				final List<GrpcSealedEntity> sealedEntities = new ArrayList<>(recordPage.getData().size());
				for (EntityClassifier ec : recordPage.getData()) {
					if (ec instanceof SealedEntity sealedEntity) {
						sealedEntities.add(
							EntityConverter.toGrpcSealedEntity(sealedEntity)
						);
					}
				}
				entityBuilder.setRecordPage(
					dataChunkBuilder
						.addAllSealedEntities(sealedEntities)
						.build()
				);
			} else {
				final List<GrpcEntityReference> entityReferences = new ArrayList<>(recordPage.getData().size());
				recordPage.stream().forEach(e -> entityReferences.add(
					GrpcEntityReference.newBuilder()
						.setEntityType(e.getType())
						.setPrimaryKey(((EntityReference) e).getPrimaryKey())
						.build())
				);
				entityBuilder.setRecordPage(
						dataChunkBuilder
							.addAllEntityReferences(entityReferences)
							.build()
					)
					.build();
			}

			responseObserver.onNext(entityBuilder.build());
		}
		responseObserver.onCompleted();
	}

	/**
	 * Normalizes the given query and optionally appends additional labels to the
	 * query's head.
	 *
	 * @param query            The query to be normalized. Must not be null.
	 * @param additionalLabels Optional list of labels to be added to the query's head. Can be null or empty.
	 * @return A normalized query object with additional labels appended if provided.
	 */
	@Nonnull
	private static Query normalizeQueryWithAddingLabel(
		@Nonnull Query query,
		@Nullable Label... additionalLabels
	) {
		if (additionalLabels == null) {
			return query.normalizeQuery();
		} else if (query.getHead() == null) {
			return Query.query(
				head(additionalLabels),
				query.getFilterBy(),
				query.getOrderBy(),
				query.getRequire()
			).normalizeQuery();
		} else if (query.getHead() instanceof Head) {
			return query.normalizeQuery(
				new LabelAppender(additionalLabels),
				null, null, null
			);
		} else {
			return Query.query(
				head(
					ArrayUtils.mergeArrays(
						new HeadConstraint[]{query.getHead()},
						additionalLabels
					)
				),
				query.getFilterBy(),
				query.getOrderBy(),
				query.getRequire()
			).normalizeQuery();
		}
	}

	/**
	 * Executes a query by parsing the provided source query, resolving its parameters,
	 * and delegating the handling to a provided consumer.
	 *
	 * @param <T>                the type of the response that extends {@link GeneratedMessageV3}
	 * @param responseObserver   the observer to stream the results back to; cannot be null
	 * @param session            the internal session used for query execution; cannot be null
	 * @param sourceQuery        the query string to be parsed and executed; cannot be null
	 * @param trackSourceQueries a flag indicating whether source queries should be tracked
	 * @param handler            a consumer that handles the parsed query and streams the results using the observer
	 */
	private static <T extends GeneratedMessageV3> void doQuery(
		@Nonnull StreamObserver<T> responseObserver,
		@Nonnull EvitaInternalSessionContract session,
		@Nonnull String sourceQuery,
		@Nonnull QueryWithParameters parsedQuery,
		boolean trackSourceQueries,
		@Nonnull QuadriConsumer<StreamObserver<T>, EvitaInternalSessionContract, Query, Label[]> handler
	) {
		final UUID sourceQueryId = trackSourceQueries ? session.recordSourceQuery(
			completeSourceQuery(sourceQuery, parsedQuery.positionalParameters(), parsedQuery.namedParameters()),
			GrpcProvider.CODE,
			null
		) : null;
		String finishedWithError = null;
		try {
			handler.accept(
				responseObserver, session, parsedQuery.parsedQuery(),
				new Label[]{
					label(Label.LABEL_SOURCE_TYPE, GRPC_SOURCE_TYPE_LABEL_VALUE),
					sourceQueryId == null ? null : label(Label.LABEL_SOURCE_QUERY, sourceQueryId)
				}
			);
		} catch (RuntimeException ex) {
			finishedWithError = ex.getMessage() == null ? ex.getClass().getName() : ex.getMessage();
			throw ex;
		} finally {
			if (trackSourceQueries) {
				session.finalizeSourceQuery(sourceQueryId, finishedWithError);
			}
		}
	}

	/**
	 * Executes a query by parsing the provided source query, resolving its parameters,
	 * and delegating the handling to a provided consumer.
	 *
	 * @param session            the internal session used for query execution; cannot be null
	 * @param sourceQuery        the query string to be parsed and executed; cannot be null
	 * @param trackSourceQueries a flag indicating whether source queries should be tracked
	 */
	private static void trackFailedQuery(
		@Nonnull EvitaInternalSessionContract session,
		@Nonnull String sourceQuery,
		@Nonnull List<Object> positionalQueryParamsList,
		@Nonnull Map<String, Object> namedQueryParamsMap,
		@Nonnull String finishedWithError,
		boolean trackSourceQueries
	) {
		if (trackSourceQueries) {
			final UUID sourceQueryId = session.recordSourceQuery(
				completeSourceQuery(sourceQuery, positionalQueryParamsList, namedQueryParamsMap),
				GrpcProvider.CODE,
				finishedWithError
			);

			session.finalizeSourceQuery(sourceQueryId, null);
		}
	}

	/**
	 * Completes the provided source query by appending every query parameter the request carried. The query string
	 * is followed by a line break and then one line per parameter: the positional parameters first, as
	 * {@code Param <n>: <value>} numbered from one, then the named parameters as {@code <name>: <value>}. If both
	 * the positional and named query parameter collections are empty, the source query is returned unchanged.
	 *
	 * @param sourceQuery               the base query string to be completed with additional parameters
	 * @param positionalQueryParamsList a list of positional query parameters to be included in the output
	 * @param namedQueryParamsMap       a map of named query parameters to be included in the output
	 * @return the completed query string with appended query parameters if applicable, otherwise the original query string
	 */
	@Nonnull
	private static String completeSourceQuery(
		@Nonnull String sourceQuery,
		@Nonnull List<Object> positionalQueryParamsList,
		@Nonnull Map<String, Object> namedQueryParamsMap
	) {
		if (positionalQueryParamsList.isEmpty() && namedQueryParamsMap.isEmpty()) {
			return sourceQuery;
		}
		final StringBuilder sb = new StringBuilder(
			sourceQuery.length() + 32 * (positionalQueryParamsList.size() + namedQueryParamsMap.size())
		);
		sb.append(sourceQuery).append("\n");
		for (int i = 0; i < positionalQueryParamsList.size(); i++) {
			final Object param = positionalQueryParamsList.get(i);
			sb.append("Param ").append(i + 1).append(": ").append(
				EvitaDataTypes.formatValue(param instanceof Serializable ser ? ser : "N/Serializable")).append(
				"\n");
		}
		for (Entry<String, Object> entry : namedQueryParamsMap.entrySet()) {
			sb.append(entry.getKey())
				.append(": ")
				.append(
					EvitaDataTypes.formatValue(
						entry.getValue() instanceof Serializable ser ? ser : "N/Serializable"
					)
				)
				.append("\n");
		}
		return sb.toString();
	}

	/**
	 * Builds the answer to a close request of a session the server terminated while suspending its catalog - the
	 * catalog's session registry still records it among the sessions its last suspension closed forcefully. No commit
	 * result exists for such a session, and an empty success would read as commit versions (0, 0) that no commit
	 * produced, so the client has to see a failure.
	 *
	 * @return the error to send to the close response observer
	 */
	@Nonnull
	private static StatusRuntimeException forcefullyClosedSessionError() {
		return Status.UNAUTHENTICATED
			.withDescription("The server closed this session before a commit result was available.")
			.asRuntimeException();
	}

	/**
	 * Reports an absent or inactive session from RPCs that are allowed through the session interceptor.
	 *
	 * @return the status returned to the caller
	 */
	@Nonnull
	private static StatusRuntimeException missingSessionError() {
		return Status.UNAUTHENTICATED
			.withDescription("Your session is either not set or is not active.")
			.asRuntimeException();
	}

	/**
	 * Sends the outcome of a commit phase to the client after the message of the previous phase. The phases complete on
	 * different threads, so a later one can be known first, and the message of the last one ends the stream.
	 *
	 * All messages go through the event loop of the call. A message sent directly could overtake one that is already
	 * queued for the client.
	 *
	 * @param previousMessage  completed once the message of the previous phase has been sent or has failed
	 * @param phaseResult      the outcome of the phase to report
	 * @param phase            the phase to report
	 * @param responseObserver the response observer through which the update is sent to the client
	 * @param eventLoop        the event loop of the call
	 * @return stage completed once the message of this phase has been sent or has failed
	 */
	@Nonnull
	private static CompletionStage<CommitVersions> sendTransactionUpdateAfter(
		@Nonnull CompletionStage<CommitVersions> previousMessage,
		@Nonnull CompletionStage<CommitVersions> phaseResult,
		@Nonnull CommitBehavior phase,
		@Nonnull StreamObserver<GrpcCloseWithProgressResponse> responseObserver,
		@Nonnull ContextAwareEventLoop eventLoop
	) {
		return previousMessage
			.handle((result, throwable) -> null)
			.thenCombine(phaseResult, (ignored, result) -> result)
			.whenCompleteAsync(
				(result, throwable) -> sendTransactionUpdate(responseObserver, result, throwable, phase), eventLoop
			);
	}

	/**
	 * Sends a transaction update to the client by responding to the provided {@link StreamObserver}.
	 * If a {@link Throwable} is provided, it sends the corresponding error to the client.
	 * Otherwise, it sends a response containing commit version details and phase status.
	 *
	 * @param responseObserver the response observer through which the update is sent to the client
	 * @param result           the commit version result containing the catalog version and schema version
	 * @param throwable        the throwable instance in case an error occurred during transaction processing
	 * @param phase            the commit behavior phase to reflect the current state of the transaction
	 */
	private static void sendTransactionUpdate(
		@Nonnull StreamObserver<GrpcCloseWithProgressResponse> responseObserver,
		@Nonnull CommitVersions result,
		@Nullable Throwable throwable,
		@Nonnull CommitBehavior phase
	) {
		if (throwable != null) {
			GlobalExceptionHandlerInterceptor.sendErrorToClient(throwable, responseObserver);
		} else {
			responseObserver.onNext(
				GrpcCloseWithProgressResponse
					.newBuilder()
					.setCatalogVersion(result.catalogVersion())
					.setCatalogSchemaVersion(result.catalogSchemaVersion())
					.setFinishedPhase(EvitaEnumConverter.toGrpcCommitPhase(phase))
					.build());
		}
	}

	/**
	 * How long a streamed response may make no progress before it is abandoned -
	 * `api.endpoints.gRPC.streamingRequestTimeoutInMillis`.
	 * Handed to every {@link GrpcOutboundGate} this service attaches.
	 */
	private final long streamingRequestTimeoutInMillis;

	public EvitaSessionService(
		@Nonnull Evita evita,
		@Nonnull HeaderOptions headers,
		long streamingRequestTimeoutInMillis
	) {
		this.streamingRequestTimeoutInMillis = streamingRequestTimeoutInMillis;
		this.evita = evita;
		this.trackSourceQueries = evita.getConfiguration().server().trafficRecording().sourceQueryTrackingEnabled();
		this.tracingContext = ExternalApiTracingContextProvider.getContext(Metadata.class, headers);
	}

	/**
	 * Produces the {@link CatalogSchema}.
	 */
	@Override
	public void getCatalogSchema(
		GrpcGetCatalogSchemaRequest request, StreamObserver<GrpcCatalogSchemaResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final SealedCatalogSchema catalogSchema = session.getCatalogSchema();
				responseObserver.onNext(
					GrpcCatalogSchemaResponse
						.newBuilder()
						.setCatalogSchema(convert(catalogSchema, request.getNameVariants()))
						.setCatalogVersion(session.getCatalogVersion())
						.setCatalogSchemaVersion(catalogSchema.version())
						.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Returns the current state of the catalog.
	 */
	@Override
	public void getCatalogState(Empty request, StreamObserver<GrpcCatalogStateResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final CatalogState catalogState = session.getCatalogState();
				responseObserver.onNext(
					GrpcCatalogStateResponse
						.newBuilder()
						.setState(toGrpcCatalogState(catalogState))
						.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Produces the {@link EntitySchema} for {@link GrpcEntitySchemaRequest#getEntityType()}.
	 */
	@Override
	public void getEntitySchema(
		GrpcEntitySchemaRequest request, StreamObserver<GrpcEntitySchemaResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final Builder responseBuilder = GrpcEntitySchemaResponse.newBuilder();
				session.getEntitySchema(request.getEntityType())
					.ifPresent(
						entitySchema -> responseBuilder.setEntitySchema(
							EntitySchemaConverter.convert(
								session.getCatalogSchema(),
								entitySchema,
								request.getNameVariants()
							)
						)
					);

				responseObserver.onNext(responseBuilder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to get set of all stored entity types by calling {@link EvitaSessionContract#getAllEntityTypes()}.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getAllEntityTypes(Empty request, StreamObserver<GrpcEntityTypesResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				responseObserver.onNext(
					GrpcEntityTypesResponse
						.newBuilder()
						.addAllEntityTypes(session.getAllEntityTypes())
						.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Starts go-live and closes the session even when the operation is refused before it can close itself.
	 *
	 * @param session the session asking to take its catalog live
	 * @param progressObserver optional observer for go-live progress
	 * @return the result of go-live, or the refusal after the session closes
	 */
	@Nonnull
	private static CompletionStage<CommitVersions> goLiveAndCloseSession(
		@Nonnull EvitaInternalSessionContract session, @Nullable IntConsumer progressObserver
	) {
		try {
			return session.goLiveAndCloseWithProgress(progressObserver).onCompletion();
		} catch (RuntimeException refusal) {
			if (!session.isActive()) {
				throw refusal;
			}
			try {
				if (session.isTransactionOpen()) {
					session.setRollbackOnly();
				}
				return session.closeNow(session.getCommitBehavior()).handle((versions, closeFailure) -> {
					if (closeFailure != null && closeFailure != refusal) {
						refusal.addSuppressed(closeFailure);
					}
					throw refusal;
				});
			} catch (Throwable cleanupFailure) {
				if (cleanupFailure != refusal) {
					refusal.addSuppressed(cleanupFailure);
				}
				throw refusal;
			}
		}
	}

	/**
	 * Method used to switch catalog state to {@link CatalogState#ALIVE} and close currently used session by calling
	 * {@link EvitaSessionContract#goLiveAndCloseWithProgress(IntConsumer)}.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void goLiveAndClose(Empty request, StreamObserver<GrpcGoLiveAndCloseResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				if (session == null) {
					responseObserver.onError(missingSessionError());
				} else {
					goLiveAndCloseSession(session, null)
						.whenComplete(
							(commitVersions, throwable) -> {
								if (throwable == null) {
									final GrpcGoLiveAndCloseResponse response = GrpcGoLiveAndCloseResponse
										.newBuilder()
										.setCatalogVersion(commitVersions.catalogVersion())
										.setCatalogSchemaVersion(commitVersions.catalogSchemaVersion())
										.setSuccess(true)
										.build();
									responseObserver.onNext(response);
									responseObserver.onCompleted();
								} else {
									GlobalExceptionHandlerInterceptor.sendErrorToClient(throwable, responseObserver);
								}
							}
						);
				}
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to switch catalog state to {@link CatalogState#ALIVE} and close currently used session by calling
	 * {@link EvitaSessionContract#goLiveAndCloseWithProgress(IntConsumer)}. This method is streaming variant of
	 * {@link #goLiveAndClose(Empty, StreamObserver)} method that returns progress of the go live operation.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void goLiveAndCloseWithProgress(
		Empty request,
		StreamObserver<GrpcGoLiveAndCloseWithProgressResponse> responseObserver
	) {
		final ServiceRequestContext serviceContext = ServiceRequestContext.current();
		// resolved before the first progress tick, so that every re-arm below restates the same budget
		// rather than compounding it. This is a stream, so it gets the streaming budget rather than the
		// call's whole-request one - a go-live phase that reports no progress for longer than
		// `api.requestTimeoutInMillis` would otherwise kill the stream mid-flight.
		final long configuredRequestTimeoutMillis = RequestTimeoutUtil.resolveStreamingBudgetMillis(
			serviceContext, this.streamingRequestTimeoutInMillis
		);
		// Armed once here, not only from inside the progress callback: the first tick is separated from
		// this point by the executor hand-off *and* by however long go-live takes to report any progress
		// at all, and none of that is covered by a re-arm that has not happened yet. Without this the
		// whole-request budget still bounds the run-up to the first tick - which is exactly the window a
		// go-live is least able to promise anything about.
		RequestTimeoutUtil.reArmRequestTimeoutIfEnabled(serviceContext, configuredRequestTimeoutMillis);
		executeWithClientContext(
			session -> {
				if (session == null) {
					responseObserver.onError(missingSessionError());
				} else {
					final CompletionStage<CommitVersions> goLiveResult = goLiveAndCloseSession(
						session, new IntConsumer() {
							private int percentDone;
							private long lastUpdate = System.currentTimeMillis();

							@Override
							public void accept(int percentDoneCurrently) {
								if (percentDoneCurrently > this.percentDone && this.lastUpdate + 1000 < System.currentTimeMillis()) {
									this.percentDone = percentDoneCurrently;
									final GrpcGoLiveAndCloseWithProgressResponse response = GrpcGoLiveAndCloseWithProgressResponse.newBuilder()
										.setProgressInPercent(this.percentDone)
										.build();
									responseObserver.onNext(response);
									this.lastUpdate = System.currentTimeMillis();
								}
								RequestTimeoutUtil.reArmRequestTimeoutIfEnabled(
									serviceContext, configuredRequestTimeoutMillis
								);
							}
						}
					);

					goLiveResult.whenComplete(
						(commitVersions, throwable) -> {
							if (throwable == null) {
								final GrpcGoLiveAndCloseWithProgressResponse response = GrpcGoLiveAndCloseWithProgressResponse.newBuilder()
									.setCatalogVersion(commitVersions.catalogVersion())
									.setCatalogSchemaVersion(commitVersions.catalogSchemaVersion())
									.setProgressInPercent(100)
									.build();
								responseObserver.onNext(response);
								responseObserver.onCompleted();
							} else {
								GlobalExceptionHandlerInterceptor.sendErrorToClient(throwable, responseObserver);
							}
						});
				}
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method allows to backup a catalog and send the backup file to the client.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void backupCatalog(
		GrpcBackupCatalogRequest request, StreamObserver<GrpcBackupCatalogResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final Task<?, FileForFetch> backupTask = session.backupCatalog(
					request.hasPastMoment() ?
						EvitaDataTypesConverter.toOffsetDateTime(request.getPastMoment()) : null,
					request.hasCatalogVersion() ? request.getCatalogVersion().getValue() : null,
					request.getIncludingWAL()
				);

				responseObserver.onNext(
					GrpcBackupCatalogResponse
						.newBuilder()
						.setTaskStatus(toGrpcTaskStatus(backupTask.getStatus()))
						.build());

				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method allows to fully backup a catalog and send the backup file to the client.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void fullBackupCatalog(Empty request, StreamObserver<GrpcFullBackupCatalogResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final Task<?, FileForFetch> backupTask = session.fullBackupCatalog();

				responseObserver.onNext(
					GrpcFullBackupCatalogResponse
						.newBuilder()
						.setTaskStatus(toGrpcTaskStatus(backupTask.getStatus()))
						.build()
				);

				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method allows to backup a catalog and stream progress updates to the client.
	 * Streaming variant of {@link #backupCatalog(GrpcBackupCatalogRequest, StreamObserver)} that
	 * sends periodic task status updates while the backup is running.
	 *
	 * @param request          backup request with parameters
	 * @param responseObserver observer on which progress updates are streamed
	 */
	@Override
	public void backupCatalogWithProgress(
		GrpcBackupCatalogRequest request,
		StreamObserver<GrpcBackupCatalogResponse> responseObserver
	) {
		final ServiceRequestContext serviceContext = ServiceRequestContext.current();
		executeWithClientContext(
			session -> {
				final Task<?, FileForFetch> backupTask = session.backupCatalog(
					request.hasPastMoment() ?
						EvitaDataTypesConverter.toOffsetDateTime(request.getPastMoment()) : null,
					request.hasCatalogVersion() ? request.getCatalogVersion().getValue() : null,
					request.getIncludingWAL()
				);

				streamBackupProgress(
					backupTask,
					status -> GrpcBackupCatalogResponse.newBuilder()
						.setTaskStatus(status)
						.build(),
					responseObserver,
					serviceContext,
					this.streamingRequestTimeoutInMillis
				);
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method allows to fully backup a catalog and stream progress updates to the client.
	 * Streaming variant of {@link #fullBackupCatalog(Empty, StreamObserver)} that
	 * sends periodic task status updates while the backup is running.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which progress updates are streamed
	 */
	@Override
	public void fullBackupCatalogWithProgress(
		Empty request,
		StreamObserver<GrpcFullBackupCatalogResponse> responseObserver
	) {
		final ServiceRequestContext serviceContext = ServiceRequestContext.current();
		executeWithClientContext(
			session -> {
				final Task<?, FileForFetch> backupTask = session.fullBackupCatalog();

				streamBackupProgress(
					backupTask,
					status -> GrpcFullBackupCatalogResponse.newBuilder()
						.setTaskStatus(status)
						.build(),
					responseObserver,
					serviceContext,
					this.streamingRequestTimeoutInMillis
				);
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Streams backup task progress updates to the client. Sends an initial status, then polls the
	 * task at ~1 second intervals, sending updates when progress changes. Re-arms the server request
	 * timeout to a fresh deadline with each sent message.
	 *
	 * @param backupTask       the backup task to monitor
	 * @param responseBuilder  function to build the gRPC response from a task status
	 * @param responseObserver observer to stream responses to
	 * @param serviceContext   Armeria service context for timeout management
	 * @param streamingRequestTimeoutInMillis
	 *                         `api.endpoints.gRPC.streamingRequestTimeoutInMillis` - the budget each
	 *                         re-arm restates. Passed in rather than read here because this helper is
	 *                         static; the poll below happens to refresh the deadline every second
	 *                         regardless of whether anything was sent, so the whole-request budget would
	 *                         also survive today - but that is an accident of the poll interval, not a
	 *                         property anyone should have to preserve.
	 * @param <T>              the gRPC response type
	 */
	private static <T> void streamBackupProgress(
		@Nonnull Task<?, FileForFetch> backupTask,
		@Nonnull Function<GrpcTaskStatus, T> responseBuilder,
		@Nonnull StreamObserver<T> responseObserver,
		@Nonnull ServiceRequestContext serviceContext,
		long streamingRequestTimeoutInMillis
	) {
		// resolved before the first message, so that every re-arm below restates the same budget rather
		// than compounding it, and from the streaming budget because this is a stream - see
		// `RequestTimeoutUtil#resolveStreamingBudgetMillis`
		final long configuredRequestTimeoutMillis = RequestTimeoutUtil.resolveStreamingBudgetMillis(
			serviceContext, streamingRequestTimeoutInMillis
		);
		// send initial status
		responseObserver.onNext(
			responseBuilder.apply(toGrpcTaskStatus(backupTask.getStatus()))
		);

		// stream progress updates until completion
		int lastProgress = -1;
		while (!backupTask.getFutureResult().isDone()) {
			try {
				backupTask.getFutureResult().get(1, TimeUnit.SECONDS);
			} catch (TimeoutException e) {
				// task still running - send update if progress changed
				final int currentProgress = backupTask.getStatus().progress();
				if (currentProgress > lastProgress) {
					lastProgress = currentProgress;
					responseObserver.onNext(
						responseBuilder.apply(toGrpcTaskStatus(backupTask.getStatus()))
					);
				}
				RequestTimeoutUtil.reArmRequestTimeoutIfEnabled(serviceContext, configuredRequestTimeoutMillis);
			} catch (ExecutionException e) {
				// task failed
				GlobalExceptionHandlerInterceptor.sendErrorToClient(
					e.getCause() != null ? e.getCause() : e, responseObserver
				);
				return;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				GlobalExceptionHandlerInterceptor.sendErrorToClient(serviceContext, e, responseObserver);
				return;
			}
		}

		// send final status and close
		responseObserver.onNext(
			responseBuilder.apply(toGrpcTaskStatus(backupTask.getStatus()))
		);
		responseObserver.onCompleted();
	}

	/**
	 * Method used to close currently used session by calling {@link EvitaSessionContract#close()}.
	 *
	 * A missing or inactive session has no commit result. The RPC responds with gRPC `UNAUTHENTICATED`.
	 *
	 * @param request          the close request; carries the commit behaviour and the client's rollback signal
	 *                         (when `rollback` is set the transaction is discarded instead of committed)
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void close(GrpcCloseRequest request, StreamObserver<GrpcCloseResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				if (session != null) {
					final CommitBehavior commitBehavior = toCommitBehavior(request.getCommitBehaviour());
					if (request.getRollback()) {
						// the client asks to discard the whole transaction (an exception escaped the transaction block
						// uncaught) — mark it rollback-only so the close below rolls back instead of committing the
						// surviving mutations, exactly as an embedded session would on an uncaught block failure
						session.setRollbackOnly();
					}
					final CommitProgress commitProgress = session.closeNowWithProgress();
					commitProgress
						.on(commitBehavior)
						.whenComplete(
							(result, throwable) -> {
								if (throwable != null) {
									GlobalExceptionHandlerInterceptor.sendErrorToClient(
										throwable,
										responseObserver
									);
								} else {
									responseObserver.onNext(
										GrpcCloseResponse.newBuilder()
											.setCatalogVersion(result.catalogVersion())
											.setCatalogSchemaVersion(result.catalogSchemaVersion())
											.build());
								}
								responseObserver.onCompleted();
							});
				} else {
					final Metadata metadata = METADATA.get();
					final String sessionId = metadata.get(
						Metadata.Key.of(SESSION_ID_HEADER, Metadata.ASCII_STRING_MARSHALLER)
					);
					if (
						sessionId != null &&
							this.evita.wasSessionForcefullyClosedForCatalog(
								request.getCatalogName(), UUIDUtil.uuid(sessionId))
					) {
						responseObserver.onError(forcefullyClosedSessionError());
					} else {
						responseObserver.onError(missingSessionError());
					}
				}
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to close currently used session by calling {@link EvitaSessionContract#close()} and return a stream
	 * that is updated with progress of the commit.
	 *
	 * A missing or inactive session has no commit result. The RPC responds with gRPC `UNAUTHENTICATED`.
	 *
	 * @param request          the close request; carries the client's rollback signal (when `rollback` is set the
	 *                         transaction is discarded instead of committed)
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void closeWithProgress(
		GrpcCloseWithProgressRequest request,
		StreamObserver<GrpcCloseWithProgressResponse> responseObserver
	) {
		final ContextAwareEventLoop eventLoop = ServiceRequestContext.current().eventLoop();
		executeWithClientContext(
			session -> {
				if (session != null) {
					if (request.getRollback()) {
						// the client asks to discard the whole transaction (an exception escaped the transaction block
						// uncaught) — mark it rollback-only so the close below rolls back instead of committing the
						// surviving mutations, exactly as an embedded session would on an uncaught block failure
						session.setRollbackOnly();
					}
					final CommitProgress commitProgress = session.closeNowWithProgress();
					// the first message waits only for its own phase
					final CompletionStage<CommitVersions> conflictResolved = commitProgress.onConflictResolved();
					final CompletionStage<CommitVersions> conflictResolutionSent = sendTransactionUpdateAfter(
						conflictResolved, conflictResolved,
						CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, responseObserver, eventLoop
					);
					final CompletionStage<CommitVersions> walPersistenceSent = sendTransactionUpdateAfter(
						conflictResolutionSent, commitProgress.onWalAppended(),
						CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, responseObserver, eventLoop
					);
					sendTransactionUpdateAfter(
						walPersistenceSent, commitProgress.onChangesVisible(),
						CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, responseObserver, eventLoop
					).whenCompleteAsync(
						// transaction reached the final phase, we can close the stream
						(result, throwable) -> responseObserver.onCompleted(), eventLoop
					);
				} else {
					final Metadata metadata = METADATA.get();
					final String sessionId = metadata
						.get(Metadata.Key.of(SESSION_ID_HEADER, Metadata.ASCII_STRING_MARSHALLER));
					if (sessionId != null && this.evita.wasSessionForcefullyClosedForCatalog(
						request.getCatalogName(), UUIDUtil.uuid(sessionId))) {
						responseObserver.onError(forcefullyClosedSessionError());
					} else {
						responseObserver.onError(missingSessionError());
					}
				}
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog expecting only one record returned by calling
	 * {@link EvitaSessionContract#queryOne(Query, Class)}.
	 *
	 * @param request          request containing query string form with possible usage of positional or named
	 *                         parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void queryOne(GrpcQueryRequest request, StreamObserver<GrpcQueryOneResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQuery(
					request.getQuery(),
					request.getPositionalQueryParamsList(),
					request.getNamedQueryParamsMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery, this.trackSourceQueries,
					EvitaSessionService::queryOneInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog expecting list of records returned by calling
	 * {@link EvitaSessionContract#queryList(Query, Class)}.
	 *
	 * @param request          request containing query string form with possible usage of positional or named
	 *                         parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void queryList(GrpcQueryRequest request, StreamObserver<GrpcQueryListResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQuery(
					request.getQuery(),
					request.getPositionalQueryParamsList(),
					request.getNamedQueryParamsMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery, this.trackSourceQueries,
					EvitaSessionService::queryListInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog calling {@link EvitaSessionContract#query(Query, Class)}.
	 *
	 * @param request          request containing query string form with possible usage of positional or named
	 *                         parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void query(GrpcQueryRequest request, StreamObserver<GrpcQueryResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQuery(
					request.getQuery(),
					request.getPositionalQueryParamsList(),
					request.getNamedQueryParamsMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery,
					this.trackSourceQueries,
					EvitaSessionService::queryInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog expecting only one record returned by calling {@link EvitaSessionContract#queryOne(Query, Class)}.
	 * This method implements UNSAFE approach where values are embedded directly into the query string.
	 *
	 * @param request          request containing query string form with possible usage of positional or named parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void queryOneUnsafe(GrpcQueryUnsafeRequest request, StreamObserver<GrpcQueryOneResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQueryUnsafe(
					request.getQuery(),
					Collections.emptyList(),
					Collections.emptyMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery,
					this.trackSourceQueries,
					EvitaSessionService::queryOneInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog expecting list of records returned by calling {@link EvitaSessionContract#queryList(Query, Class)}.
	 * This method implements UNSAFE approach where values are embedded directly into the query string.
	 *
	 * @param request          request containing query string form with possible usage of positional or named parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void queryListUnsafe(
		GrpcQueryUnsafeRequest request, StreamObserver<GrpcQueryListResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQueryUnsafe(
					request.getQuery(),
					Collections.emptyList(),
					Collections.emptyMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery,
					this.trackSourceQueries,
					EvitaSessionService::queryListInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to query catalog calling {@link EvitaSessionContract#query(Query, Class)}.
	 * This method implements UNSAFE approach where values are embedded directly into the query string.
	 *
	 * @param request          request containing query string form with possible usage of positional or named parameters and their respective collections
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void queryUnsafe(GrpcQueryUnsafeRequest request, StreamObserver<GrpcQueryResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQueryUnsafe(
					request.getQuery(),
					Collections.emptyList(),
					Collections.emptyMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery,
					this.trackSourceQueries,
					EvitaSessionService::queryInternal
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to get entity by calling
	 * {@link EvitaSessionContract#getEntity(String, int, EntityContentRequire...)}.
	 *
	 * @param request          request containing entity type, primary key and
	 *                         string form of {@link EntityContentRequire}
	 *                         constraints
	 * @param responseObserver observer on which errors might be thrown and result
	 *                         returned
	 */
	@Override
	public void getEntity(GrpcEntityRequest request, StreamObserver<GrpcEntityResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final String require = request.getRequire();
				final Optional<SealedEntity> entity;
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);
				final Scope[] scopes = request.getScopesList()
					.stream()
					.map(EvitaEnumConverter::toScope)
					.toArray(Scope[]::new);

				entity = scopes.length == 0 ?
					session.getEntity(request.getEntityType(), request.getPrimaryKey(), entityContentRequires) :
					session.getEntity(
						request.getEntityType(), request.getPrimaryKey(), scopes,
						entityContentRequires
					);

				final GrpcEntityResponse.Builder evitaEntityResponseBuilder = GrpcEntityResponse.newBuilder();
				entity.ifPresent(it -> {
					evitaEntityResponseBuilder.setEntity(EntityConverter.toGrpcSealedEntity(it));
				});
				responseObserver.onNext(evitaEntityResponseBuilder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Updates the catalog schema based on the provided schema mutations.
	 * This method processes a gRPC update catalog schema request, converting the specified schema mutations,
	 * applying the mutations to the catalog schema, and responding with the updated schema version.
	 *
	 * @param request          The gRPC request containing the schema mutations to be applied to the catalog schema.
	 * @param responseObserver The stream observer used to send the response back to the client with the result
	 *                         of the catalog schema update, including the new schema version.
	 */
	@Override
	public void updateCatalogSchema(
		GrpcUpdateCatalogSchemaRequest request, StreamObserver<GrpcUpdateCatalogSchemaResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final LocalCatalogSchemaMutation[] schemaMutations = request
					.getSchemaMutationsList()
					.stream()
					.map(DelegatingLocalCatalogSchemaMutationConverter.INSTANCE::convert)
					.toArray(LocalCatalogSchemaMutation[]::new);

				final int newSchemaVersion = session.updateCatalogSchema(schemaMutations);
				final GrpcUpdateCatalogSchemaResponse response = GrpcUpdateCatalogSchemaResponse
					.newBuilder()
					.setVersion(newSchemaVersion)
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Updates and retrieves the catalog schema by applying a list of schema mutations.
	 *
	 * @param request          the request containing a list of schema mutations to be applied.
	 * @param responseObserver the response observer to send the updated catalog schema.
	 */
	@Override
	public void updateAndFetchCatalogSchema(
		GrpcUpdateCatalogSchemaRequest request,
		StreamObserver<GrpcUpdateAndFetchCatalogSchemaResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final LocalCatalogSchemaMutation[] schemaMutations = request
					.getSchemaMutationsList()
					.stream()
					.map(DelegatingLocalCatalogSchemaMutationConverter.INSTANCE::convert)
					.toArray(LocalCatalogSchemaMutation[]::new);

				final SealedCatalogSchema newCatalogSchema = session.updateAndFetchCatalogSchema(schemaMutations);
				final GrpcUpdateAndFetchCatalogSchemaResponse response = GrpcUpdateAndFetchCatalogSchemaResponse
					.newBuilder()
					.setCatalogSchema(convert(newCatalogSchema, false))
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Defines an entity schema for the given entity type based on the provided request
	 * and sends the response to the caller through the response observer.
	 *
	 * @param request          The gRPC request containing the details for defining the entity schema,
	 *                         including the target entity type and other related information.
	 * @param responseObserver A stream observer for sending the gRPC response back to the caller
	 *                         with the result of the entity schema definition or any error information.
	 */
	@Override
	public void defineEntitySchema(
		GrpcDefineEntitySchemaRequest request, StreamObserver<GrpcDefineEntitySchemaResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final EntitySchemaBuilder entitySchemaBuilder = session.defineEntitySchema(request.getEntityType());

				final GrpcDefineEntitySchemaResponse response = GrpcDefineEntitySchemaResponse
					.newBuilder()
					.setEntitySchema(
						EntitySchemaConverter.convert(
							session.getCatalogSchema(),
							entitySchemaBuilder.toInstance(),
							false
						)
					)
					.build();
				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Updates the entity schema based on the given request and streams back the response.
	 * This method processes the schema mutation provided in the request, updates the entity
	 * schema in the session, and sends the new schema version in the response.
	 *
	 * @param request          The gRPC request containing the schema mutation to be applied.
	 * @param responseObserver The stream observer used to send the gRPC response containing
	 *                         the updated schema version and to signal the completion of
	 *                         the request processing.
	 */
	@Override
	public void updateEntitySchema(
		GrpcUpdateEntitySchemaRequest request, StreamObserver<GrpcUpdateEntitySchemaResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final ModifyEntitySchemaMutation schemaMutation = ModifyEntitySchemaMutationConverter.INSTANCE
					.convert(request.getSchemaMutation());

				final int newSchemaVersion = session.updateEntitySchema(schemaMutation);
				final GrpcUpdateEntitySchemaResponse response = GrpcUpdateEntitySchemaResponse
					.newBuilder()
					.setVersion(newSchemaVersion)
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Updates an entity schema based on the provided mutation and fetches the updated schema.
	 * This method integrates with a gRPC service and uses the provided request to apply schema updates,
	 * returning the updated schema as part of the response.
	 *
	 * @param request The gRPC request containing the schema mutation which specifies the updates to be applied
	 *                to the entity schema.
	 */
	@Override
	public void updateAndFetchEntitySchema(
		GrpcUpdateEntitySchemaRequest request,
		StreamObserver<GrpcUpdateAndFetchEntitySchemaResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final ModifyEntitySchemaMutation schemaMutation =
					ModifyEntitySchemaMutationConverter.INSTANCE.convert(request.getSchemaMutation());
				final SealedEntitySchema newEntitySchema = session.updateAndFetchEntitySchema(schemaMutation);

				final GrpcUpdateAndFetchEntitySchemaResponse response = GrpcUpdateAndFetchEntitySchemaResponse
					.newBuilder()
					.setEntitySchema(
						EntitySchemaConverter.convert(
							session.getCatalogSchema(),
							newEntitySchema,
							false
						)
					)
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to delete collection by calling {@link EvitaSessionContract#deleteCollection(String)}.
	 *
	 * @param request          request containing name of collection which is to be deleted
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void deleteCollection(
		GrpcDeleteCollectionRequest request, StreamObserver<GrpcDeleteCollectionResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				responseObserver.onNext(
					GrpcDeleteCollectionResponse
						.newBuilder()
						.setDeleted(session.deleteCollection(request.getEntityType()))
						.build()
				);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to rename one collection to a new name.
	 *
	 * @param request          request containing entity type and new - renamed entity type
	 * @param responseObserver observer on which errors might be thrown and result returned
	 * @see EvitaSessionContract#renameCollection(String, String) (String, String)
	 */
	@Override
	public void renameCollection(
		GrpcRenameCollectionRequest request, StreamObserver<GrpcRenameCollectionResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final boolean renamed = session.renameCollection(request.getEntityType(), request.getNewName());

				final GrpcRenameCollectionResponse response = GrpcRenameCollectionResponse
					.newBuilder()
					.setRenamed(renamed)
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to replace one collection with another.
	 *
	 * @param request          request containing entity type and replaced entity type
	 * @param responseObserver observer on which errors might be thrown and result returned
	 * @see EvitaSessionContract#replaceCollection(String, String)
	 */
	@Override
	public void replaceCollection(
		GrpcReplaceCollectionRequest request, StreamObserver<GrpcReplaceCollectionResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final boolean replaced = session.replaceCollection(
					request.getEntityTypeToBeReplaced(), request.getEntityTypeToBeReplacedWith());

				final GrpcReplaceCollectionResponse response = GrpcReplaceCollectionResponse
					.newBuilder()
					.setReplaced(replaced)
					.build();

				responseObserver.onNext(response);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to get size of specified collection by calling {@link EvitaSessionContract#getEntityCollectionSize(String)}.
	 *
	 * @param request          request containing name of collection which size is to be returned
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getEntityCollectionSize(
		GrpcEntityCollectionSizeRequest request,
		StreamObserver<GrpcEntityCollectionSizeResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				responseObserver.onNext(
					GrpcEntityCollectionSizeResponse
						.newBuilder()
						.setSize(session.getEntityCollectionSize(request.getEntityType()))
						.build()
				);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to upsert or removing entities by internally calling
	 * {@link EvitaSessionContract#upsertEntity(EntityMutation)} with passing a custom collection of mutations processed
	 * by {@link DelegatingLocalMutationConverter}.
	 *
	 * @param request          request containing mutation to be performed
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void upsertEntity(
		GrpcUpsertEntityRequest request, StreamObserver<GrpcUpsertEntityResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final GrpcUpsertEntityResponse.Builder builder = GrpcUpsertEntityResponse.newBuilder();
				final EntityMutation entityMutation = DelegatingEntityMutationConverter.INSTANCE.convert(
					request.getEntityMutation());

				final String require = request.getRequire();
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);

				final int schemaVersion = session.getCatalogSchema().version();
				if (ArrayUtils.isEmpty(entityContentRequires)) {
					final EntityReferenceContract entityReference = session.upsertEntity(entityMutation);
					if (entityReference instanceof EntityReferenceWithAssignedPrimaryKeys erwapk) {
						final GrpcEntityReferenceWithAssignedPrimaryKeys.Builder mappingBuilder = GrpcEntityReferenceWithAssignedPrimaryKeys
							.newBuilder()
							.setEntityType(erwapk.getType())
							.setPrimaryKey(erwapk.getPrimaryKey());
						erwapk.reassignedReferenceKeys()
							.entrySet()
							.stream()
							.map(
								entry -> {
									final ReferenceKey original = entry.getKey().referenceKey();
									final ReferenceKey reassigned = entry.getValue();
									return GrpcReferenceKeyPair
										.newBuilder()
										.setReferenceName(original.referenceName())
										.setPrimaryKey(original.primaryKey())
										.setOriginalInternalPrimaryKey(original.internalPrimaryKey())
										.setReassignedInternalPrimaryKey(reassigned.internalPrimaryKey())
										.build();
								}
							).forEach(mappingBuilder::addReassignedReferenceKeys);
						builder.setEntityReferenceWithAssignedPrimaryKeys(
							mappingBuilder.build()
						);
					} else {
						builder.setEntityReference(
							GrpcEntityReference.newBuilder()
								.setEntityType(entityReference.getType())
								.setPrimaryKey(entityReference.getPrimaryKey())
								.build()
						);
					}
				} else {
					final SealedEntity updatedEntity = session.upsertAndFetchEntity(
						entityMutation, entityContentRequires);
					builder.setEntity(EntityConverter.toGrpcSealedEntity(updatedEntity));
				}
				final int updatedSchemaVersion = session.getCatalogSchema().version();
				if (updatedSchemaVersion != schemaVersion) {
					builder.setCatalogSchemaVersion(updatedSchemaVersion);
				}
				responseObserver.onNext(builder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to remove single entity by primary key by calling {@link EvitaSessionContract#deleteEntity(String, int)}.
	 *
	 * @param request          request containing entity type and primary key of removed entity
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void deleteEntity(
		GrpcDeleteEntityRequest request, StreamObserver<GrpcDeleteEntityResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final String entityType = request.getEntityType();
				final int primaryKey = request.getPrimaryKey().getValue();
				final String require = request.getRequire();
				final Optional<SealedEntity> entity;
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);

				final boolean deleted;
				if (ArrayUtils.isEmpty(entityContentRequires)) {
					entity = empty();
					deleted = session.deleteEntity(entityType, primaryKey);
				} else {
					entity = session.deleteEntity(entityType, primaryKey, entityContentRequires);
					deleted = entity.isPresent();
				}

				final GrpcDeleteEntityResponse.Builder response = GrpcDeleteEntityResponse.newBuilder();
				if (deleted) {
					response.setEntityReference(
						GrpcEntityReference
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(primaryKey)
							.build()
					);
				}
				entity.ifPresent(it -> {
					response.setEntity(EntityConverter.toGrpcSealedEntity(it));
				});
				responseObserver.onNext(
					response.build()
				);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to remove single entity along with its nested hierarchy tree by primary key by calling
	 * {@link EvitaSessionContract#deleteEntityAndItsHierarchy(String, int)} .
	 *
	 * @param request          request containing entity type and primary key of removed entity
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void deleteEntityAndItsHierarchy(
		GrpcDeleteEntityRequest request,
		StreamObserver<GrpcDeleteEntityAndItsHierarchyResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final String entityType = request.getEntityType();
				final int primaryKey = request.getPrimaryKey().getValue();
				final String require = request.getRequire();
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);

				final DeletedHierarchy<SealedEntity> deletedHierarchy = session.deleteEntityAndItsHierarchy(
					entityType, primaryKey, entityContentRequires);

				final GrpcDeleteEntityAndItsHierarchyResponse.Builder response = GrpcDeleteEntityAndItsHierarchyResponse
					.newBuilder()
					.addAllDeletedEntityPrimaryKeys(
						Arrays.stream(deletedHierarchy.deletedEntityPrimaryKeys())
							.boxed()
							.toList()
					)
					.setDeletedEntities(deletedHierarchy.deletedEntities());
				ofNullable(deletedHierarchy.deletedRootEntity())
					.ifPresent(it -> {
						response.setDeletedRootEntity(EntityConverter.toGrpcSealedEntity(it));
					});
				responseObserver.onNext(response.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to remove multiple entities by query by calling {@link EvitaSessionContract#deleteEntities(Query)}.
	 *
	 * @param request          request containing the removal query
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void deleteEntities(
		GrpcDeleteEntitiesRequest request, StreamObserver<GrpcDeleteEntitiesResponse> responseObserver) {
		executeWithClientContext(
			session -> ofNullable(
				QueryUtil.parseQuery(
					request.getQuery(),
					request.getPositionalQueryParamsList(),
					request.getNamedQueryParamsMap(),
					responseObserver,
					(sourceQuery, positionalParams, namedParams, error) ->
						trackFailedQuery(
							session, sourceQuery, positionalParams, namedParams, error,
							this.trackSourceQueries
						)
				)
			).ifPresent(
				theQuery -> doQuery(
					responseObserver, session,
					request.getQuery(),
					theQuery,
					this.trackSourceQueries,
					(
						grpcDeleteEntitiesResponseStreamObserver,
						evitaInternalSessionContract,
						query,
						label
					) -> {
						if (query != null) {
							final int deletedEntities;
							final SealedEntity[] deletedEntityBodies;
							if (query.getRequire() == null ||
								FinderVisitor.findConstraints(
										query.getRequire(),
										EntityFetch.class::isInstance
									)
									.isEmpty()) {
								deletedEntities = session.deleteEntities(query);
								deletedEntityBodies = null;
							} else {
								deletedEntityBodies = session
									.deleteSealedEntitiesAndReturnBodies(query);
								deletedEntities = deletedEntityBodies.length;
							}

							final GrpcDeleteEntitiesResponse.Builder response = GrpcDeleteEntitiesResponse
								.newBuilder()
								.setDeletedEntities(deletedEntities);
							ofNullable(deletedEntityBodies)
								.ifPresent(
									it -> {
										Arrays.stream(it)
											.map(entity -> EntityConverter
												.toGrpcSealedEntity(
													entity
												)
											).forEach(response::addDeletedEntityBodies);
									}
								);
							responseObserver.onNext(response.build());
						}
						responseObserver.onCompleted();
					}
				)
			),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to archive single entity by primary key by calling
	 * {@link EvitaSessionContract#archiveEntity(String, int)}.
	 *
	 * @param request          request containing entity type and primary key of archived entity
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void archiveEntity(
		GrpcArchiveEntityRequest request, StreamObserver<GrpcArchiveEntityResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final String entityType = request.getEntityType();
				final int primaryKey = request.getPrimaryKey().getValue();
				final String require = request.getRequire();
				final Optional<SealedEntity> entity;
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);

				final boolean archived;
				if (ArrayUtils.isEmpty(entityContentRequires)) {
					entity = empty();
					archived = session.archiveEntity(entityType, primaryKey);
				} else {
					entity = session.archiveEntity(entityType, primaryKey, entityContentRequires);
					archived = entity.isPresent();
				}

				final GrpcArchiveEntityResponse.Builder response = GrpcArchiveEntityResponse.newBuilder();
				if (archived) {
					response.setEntityReference(
						GrpcEntityReference
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(primaryKey)
							.build());
				}
				entity.ifPresent(
					it -> {
						response.setEntity(EntityConverter.toGrpcSealedEntity(it));
					}
				);
				responseObserver.onNext(response.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method used to restore single entity by primary key by calling {@link EvitaSessionContract#restoreEntity(String, int)}.
	 *
	 * @param request          request containing entity type and primary key of restored entity
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void restoreEntity(
		GrpcRestoreEntityRequest request, StreamObserver<GrpcRestoreEntityResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final String entityType = request.getEntityType();
				final int primaryKey = request.getPrimaryKey().getValue();
				final String require = request.getRequire();
				final Optional<SealedEntity> entity;
				final EntityContentRequire[] entityContentRequires = require.isEmpty() ?
					EntityContentRequire.EMPTY_ARRAY :
					QueryUtil.parseEntityRequiredContents(
						request.getRequire(),
						request.getPositionalQueryParamsList(),
						request.getNamedQueryParamsMap(),
						responseObserver
					);

				final boolean restored;
				if (ArrayUtils.isEmpty(entityContentRequires)) {
					entity = empty();
					restored = session.restoreEntity(entityType, primaryKey);
				} else {
					entity = session.restoreEntity(entityType, primaryKey, entityContentRequires);
					restored = entity.isPresent();
				}

				final GrpcRestoreEntityResponse.Builder response = GrpcRestoreEntityResponse.newBuilder();
				if (restored) {
					response.setEntityReference(
						GrpcEntityReference
							.newBuilder()
							.setEntityType(entityType)
							.setPrimaryKey(primaryKey)
							.build());
				}
				entity.ifPresent(
					it -> {
						response.setEntity(EntityConverter.toGrpcSealedEntity(it));
					}
				);
				responseObserver.onNext(response.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Applies the specified mutation to an entity in the system using the provided
	 * gRPC request.
	 * Converts the {@code GrpcEntityMutation} request to an internal format and
	 * applies it within
	 * the session context. After successful application, the method sends an
	 * acknowledgment using
	 * the {@code responseObserver}.
	 *
	 * @param request          The gRPC request containing the details of the entity
	 *                         mutation to be applied.
	 * @param responseObserver The stream observer to send responses back to the
	 *                         client, which indicates
	 *                         the success or failure of the mutation operation.
	 */
	@Override
	public void applyMutation(GrpcEntityMutation request, StreamObserver<Empty> responseObserver) {
		executeWithClientContext(
			session -> {
				session.applyMutation(DelegatingEntityMutationConverter.INSTANCE.convert(request));
				responseObserver.onNext(Empty.newBuilder().build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method returns current transaction id if any is opened, and whether that transaction can only be rolled back.
	 *
	 * @param request          empty request
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getTransactionId(Empty request, StreamObserver<GrpcTransactionResponse> responseObserver) {
		executeWithClientContext(
			session -> {
				final GrpcTransactionResponse.Builder builder = GrpcTransactionResponse
					.newBuilder();
				session.getOpenedTransactionId()
					.ifPresent(txId -> builder.setTransactionId(toGrpcUuid(txId)));
				responseObserver.onNext(
					builder
						.setCatalogVersion(session.getCatalogVersion())
						.setRollbackOnly(session.isRollbackOnly())
						.build()
				);
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Returns the catalog version closest to the requested moment - the first one introduced after it or the last one
	 * introduced before it, depending on the requested time flow.
	 *
	 * @param request          request containing the moment in time and the time flow
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getCatalogVersionAt(
		GrpcCatalogVersionAtRequest request,
		StreamObserver<GrpcCatalogVersionAtResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final OffsetDateTime theMoment = request.hasTheMoment() ?
					toOffsetDateTime(request.getTheMoment()) : null;
				final MaterializedVersionBlock catalogVersionAt = request.getTimeFlow() == GrpcTimeFlow.BEFORE ?
					session.getLastCatalogVersionBefore(theMoment) : session.getFirstCatalogVersionAfter(theMoment);
				responseObserver.onNext(
					GrpcCatalogVersionAtResponse
						.newBuilder()
						.setStartVersion(catalogVersionAt.startVersion())
						.setEndVersion(catalogVersionAt.endVersion())
						.setIntroducedAt(toGrpcOffsetDateTime(catalogVersionAt.introducedAt()))
						.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Extracts the {@code sinceVersion} that a paged mutation-history converter ({@link ChangeCaptureConverter#toChangeCaptureRequest(GetMutationsHistoryPageRequest, long, StreamDirection)}
	 * or {@link ChangeCaptureConverter#toChangeCaptureRequestForward}) resolved, so it can be echoed back on the
	 * response. Both converters always resolve it to a concrete value; a `null` here would mean one of them was
	 * changed to leave it unset, which is a programming error, not a state a caller can hit at runtime.
	 *
	 * @param changeCaptureRequest request produced by one of the paged mutation-history converters
	 * @return the resolved catalog version
	 */
	private static long echoedSinceVersion(@Nonnull ChangeCatalogCaptureRequest changeCaptureRequest) {
		final Long sinceVersion = changeCaptureRequest.sinceVersion();
		Assert.isPremiseValid(
			sinceVersion != null,
			() -> new GenericEvitaInternalError(
				"Paged mutation-history request must always resolve `sinceVersion` to a concrete value!"
			)
		);
		return sinceVersion;
	}

	/**
	 * Fetches one page of grouped mutation-history records from an already direction-resolved capture stream,
	 * writes the corresponding change-capture events onto {@code builder} and sets {@code hasNext} - shared by
	 * {@link #getMutationsHistoryPage} (reverse) and {@link #getMutationsHistoryPageForward} (forward), which
	 * differ only in which stream direction they open and where the traversal's stop boundary lies.
	 *
	 * @param builder                response builder to populate
	 * @param mutationsHistoryStream direction-resolved capture stream; opened and closed by the caller
	 * @param withinBounds           predicate over a record's leading version that keeps the traversal going;
	 *                                checked before paging so the stream can stop as soon as the bound is crossed
	 *                                instead of always paying the cost of skipping to the requested page first
	 * @param firstRecordNumber      zero-based index of the first record to include on this page
	 * @param pageSize               maximum number of records to include on this page
	 */
	private static void populateMutationsHistoryPage(
		@Nonnull GetMutationsHistoryPageResponse.Builder builder,
		@Nonnull Stream<ChangeCatalogCapture> mutationsHistoryStream,
		@Nonnull LongPredicate withinBounds,
		int firstRecordNumber,
		int pageSize
	) {
		try (
			final Stream<List<ChangeCatalogCapture>> recordStream =
				ChangeCatalogCaptureRecords.groupIntoRecords(mutationsHistoryStream)
		) {
			final List<List<ChangeCatalogCapture>> fetchedRecords = recordStream
				.takeWhile(changeCaptureRecord -> withinBounds.test(changeCaptureRecord.getFirst().version()))
				.skip(firstRecordNumber)
				// one extra record fetched to detect whether a following page exists
				.limit(pageSize + 1L)
				.toList();

			final boolean hasNext = fetchedRecords.size() > pageSize;
			final List<List<ChangeCatalogCapture>> pageRecords = hasNext ?
				fetchedRecords.subList(0, pageSize) : fetchedRecords;
			pageRecords.forEach(
				changeCaptureRecord -> changeCaptureRecord.forEach(
					cdcEvent -> builder.addChangeCapture(
						ChangeCaptureConverter.toGrpcChangeCatalogCapture(cdcEvent)
					)
				)
			);
			builder.setHasNext(hasNext);
		}
	}

	/**
	 * Method returns page of historical mutations in the form of change capture events that match given criteria and
	 * pagination settings.
	 *
	 * @param request          request containing the criteria and pagination settings
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getMutationsHistoryPage(
		GetMutationsHistoryPageRequest request,
		StreamObserver<GetMutationsHistoryPageResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final GetMutationsHistoryPageResponse.Builder builder = GetMutationsHistoryPageResponse
					.newBuilder();
				final int page = request.hasPage() ? request.getPage().getValue() : 1;
				final int pageSize = request.hasPageSize() ? request.getPageSize().getValue() : 20;
				final Long firstRequestedCatalogVersion;
				final Long lastRequestedCatalogVersion;
				if (request.hasTimeFrame()) {
					final DateTimeRange requestedTimeFrame = toDateTimeRange(request.getTimeFrame());
					firstRequestedCatalogVersion = requestedTimeFrame.getPreciseFrom() != null ?
						session.getFirstCatalogVersionAfter(requestedTimeFrame.getPreciseFrom()).startVersion() : null;
					// `.endVersion()`, not `.startVersion()`: a checkpoint block can batch several catalog
					// versions together (default checkpoint interval is 1000ms), and `endVersion` is the one
					// actually current as of that checkpoint - `startVersion` is only the lowest version in the
					// same batch, which would silently drop the later versions in that batch from the result
					lastRequestedCatalogVersion = requestedTimeFrame.getPreciseTo() != null ?
						(firstRequestedCatalogVersion == null ?
							session.getLastCatalogVersionBefore(requestedTimeFrame.getPreciseTo()).endVersion() :
							Math.max(
								firstRequestedCatalogVersion + 1,
								session.getLastCatalogVersionBefore(requestedTimeFrame.getPreciseTo()).endVersion()
							)
						) : null;
				} else {
					firstRequestedCatalogVersion = null;
					lastRequestedCatalogVersion = null;
				}
				final ChangeCatalogCaptureRequest changeCaptureRequest = ChangeCaptureConverter.toChangeCaptureRequest(
					request,
					lastRequestedCatalogVersion != null ?
						lastRequestedCatalogVersion : session.getCatalogVersion(),
					StreamDirection.REVERSE
				);
				// echoed back so the client can pin it as `sinceVersion` on subsequent pages - see the
				// proto comments on GetMutationsHistoryPageRequest/Response for why that matters
				builder.setSinceVersion(echoedSinceVersion(changeCaptureRequest));
				final int firstRecordNumber = PaginatedList.getFirstItemNumberForPage(page, pageSize);
				try (
					final Stream<ChangeCatalogCapture> mutationsHistoryStream =
						session.getMutationsHistoryReversed(changeCaptureRequest)
				) {
					populateMutationsHistoryPage(
						builder,
						mutationsHistoryStream,
						version -> firstRequestedCatalogVersion == null || version > firstRequestedCatalogVersion,
						firstRecordNumber,
						pageSize
					);
				}
				responseObserver.onNext(builder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method returns page of historical mutations in the form of change capture events that match given criteria and
	 * pagination settings, in chronological (oldest-first) order - the forward counterpart of
	 * {@link #getMutationsHistoryPage}.
	 *
	 * @param request          request containing the criteria and pagination settings
	 * @param responseObserver observer on which errors might be thrown and result returned
	 */
	@Override
	public void getMutationsHistoryPageForward(
		GetMutationsHistoryPageRequest request,
		StreamObserver<GetMutationsHistoryPageResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final GetMutationsHistoryPageResponse.Builder builder = GetMutationsHistoryPageResponse
					.newBuilder();
				final int page = request.hasPage() ? request.getPage().getValue() : 1;
				final int pageSize = request.hasPageSize() ? request.getPageSize().getValue() : 20;
				// unlike the reverse handler, `from` resolves the anchor (floor) here and `to` resolves the
				// stop bound - forward traversal starts at the lower time-frame edge and stops at the upper one,
				// the opposite pairing of roles from the reverse handler above
				final Long anchorCatalogVersion;
				final Long stopCatalogVersion;
				if (request.hasTimeFrame()) {
					final DateTimeRange requestedTimeFrame = toDateTimeRange(request.getTimeFrame());
					final OffsetDateTime preciseFrom = requestedTimeFrame.getPreciseFrom();
					final MaterializedVersionBlock anchorBlock = preciseFrom != null ?
						session.getFirstCatalogVersionAfter(preciseFrom) : null;
					anchorCatalogVersion = anchorBlock == null ? null :
						// a `from` in the future can never have any committed data - push the anchor past the
						// end of *known* history so the WAL reader naturally yields an empty result, instead of
						// the checkpoint-based version index's usual clamp to the newest known block. A `from`
						// in the past that also resolves to the newest block is left as `startVersion()` as-is:
						// checkpointing lags real commits by up to the configured checkpoint interval, and
						// there is no lag-free way to tell "nothing was ever committed after this" apart from
						// "committed after this but not yet checkpointed" - time-to-version resolution here is
						// inherently checkpoint-granular, not exact, matching the reverse RPC's same limitation
						preciseFrom.isAfter(OffsetDateTime.now()) ?
							anchorBlock.endVersion() + 1 : anchorBlock.startVersion();
					// `.endVersion()`, not `.startVersion()` - see the identical comment in the reverse handler
					// above for why: a checkpoint block can batch several catalog versions together, and
					// `endVersion` is the one actually current as of that checkpoint
					stopCatalogVersion = requestedTimeFrame.getPreciseTo() != null ?
						(anchorCatalogVersion == null ?
							session.getLastCatalogVersionBefore(requestedTimeFrame.getPreciseTo()).endVersion() :
							Math.max(
								anchorCatalogVersion,
								session.getLastCatalogVersionBefore(requestedTimeFrame.getPreciseTo()).endVersion()
							)
						) : null;
				} else {
					anchorCatalogVersion = null;
					stopCatalogVersion = null;
				}
				final ChangeCatalogCaptureRequest changeCaptureRequest = ChangeCaptureConverter.toChangeCaptureRequestForward(
					request,
					anchorCatalogVersion != null ?
						anchorCatalogVersion : session.getFirstCatalogVersionAfter(null).startVersion()
				);
				// echoed back so the client can pin it as `sinceVersion` on subsequent pages - see the
				// proto comments on GetMutationsHistoryPageRequest/Response for why that matters
				builder.setSinceVersion(echoedSinceVersion(changeCaptureRequest));
				final int firstRecordNumber = PaginatedList.getFirstItemNumberForPage(page, pageSize);
				try (
					final Stream<ChangeCatalogCapture> mutationsHistoryStream =
						session.getMutationsHistoryForward(changeCaptureRequest)
				) {
					populateMutationsHistoryPage(
						builder,
						mutationsHistoryStream,
						version -> stopCatalogVersion == null || version <= stopCatalogVersion,
						firstRecordNumber,
						pageSize
					);
				}
				responseObserver.onNext(builder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Streams all historical mutations in the form of change capture events that match the given criteria - shared
	 * by {@link #getMutationsHistory} (reverse) and {@link #getMutationsHistoryForward} (forward), which differ
	 * only in which direction-resolved session method supplies the underlying capture stream.
	 *
	 * @param request                request containing the criteria
	 * @param responseObserver       observer on which errors might be thrown and result returned
	 * @param methodName             name of the history RPC being served
	 * @param mutationsHistoryStream direction-resolved session method to open the capture stream with
	 */
	private void streamMutationsHistory(
		@Nonnull GetMutationsHistoryRequest request,
		@Nonnull StreamObserver<GetMutationsHistoryResponse> responseObserver,
		@Nonnull String methodName,
		@Nonnull BiFunction<EvitaInternalSessionContract, ChangeCatalogCaptureRequest, Stream<ChangeCatalogCapture>> mutationsHistoryStream
	) {
		final ServerCallStreamObserver<GetMutationsHistoryResponse> serverCallStreamObserver =
			(ServerCallStreamObserver<GetMutationsHistoryResponse>) responseObserver;

		// Cancellation wakes the worker. The worker closes the stream after it stops reading the WAL.
		final GrpcOutboundGate outboundGate = GrpcOutboundGate.attach(
			serverCallStreamObserver,
			methodName,
			() -> log.info("Client cancelled the mutation history request."),
			this.streamingRequestTimeoutInMillis
		);

		executeWithClientContext(
			session -> {
				if (outboundGate.isTransportGone()) {
					return;
				}
				try (
					final Stream<ChangeCatalogCapture> capturedMutations = mutationsHistoryStream.apply(
						session, ChangeCaptureConverter.toChangeCaptureRequest(request)
					)
				) {
					// pulled through an iterator rather than `forEach` so the loop can stop early when
					// the client disappears - the captures are produced lazily, so abandoning it here
					// also stops the underlying WAL reads
					final Iterator<ChangeCatalogCapture> captureIterator = capturedMutations.iterator();
					while (!outboundGate.isTransportGone() && captureIterator.hasNext()) {
						if (!outboundGate.awaitWritable()) {
							log.debug("Client of `{}` disconnected, abandoning stream.", methodName);
							return;
						}
						final GetMutationsHistoryResponse.Builder builder = GetMutationsHistoryResponse
							.newBuilder();
						final GrpcChangeCatalogCapture event = ChangeCaptureConverter
							.toGrpcChangeCatalogCapture(captureIterator.next());
						// we send mutations one by one, but we may want to send them in batches in the future
						builder.addChangeCapture(event);
						// the Armeria deadline is re-armed by `awaitWritable` above, per granted message -
						// see `GrpcOutboundGate#grantNextMessageWindow`
						responseObserver.onNext(builder.build());
					}
				}
				if (outboundGate.isTransportGone()) {
					return;
				}
				// the final capture's window is the only one still standing - give the half-close a
				// full budget of its own
				outboundGate.grantCompletionWindow();
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Method returns all historical mutations in the form of change capture events
	 * that match given criteria.
	 *
	 * @param request          request containing the criteria
	 * @param responseObserver observer on which errors might be thrown and result
	 *                         returned
	 */
	@Override
	public void getMutationsHistory(
		GetMutationsHistoryRequest request, StreamObserver<GetMutationsHistoryResponse> responseObserver
	) {
		streamMutationsHistory(
			request, responseObserver, "getMutationsHistory",
			EvitaInternalSessionContract::getMutationsHistoryReversed
		);
	}

	/**
	 * Method returns all historical mutations in the form of change capture events that match given criteria, in
	 * chronological (oldest-first) order - the forward counterpart of {@link #getMutationsHistory}.
	 *
	 * @param request          request containing the criteria
	 * @param responseObserver observer on which errors might be thrown and result
	 *                         returned
	 */
	@Override
	public void getMutationsHistoryForward(
		GetMutationsHistoryRequest request, StreamObserver<GetMutationsHistoryResponse> responseObserver
	) {
		streamMutationsHistory(
			request, responseObserver, "getMutationsHistoryForward",
			EvitaInternalSessionContract::getMutationsHistoryForward
		);
	}

	/**
	 * Retrieves the transaction overview based on the provided request and sends the response back
	 * through the specified response observer. This method processes catalog version descriptors and
	 * converts them into gRPC transaction overview objects to be sent as part of the response.
	 *
	 * @param request          the request containing the catalog version information to retrieve the transaction
	 *                         overview
	 * @param responseObserver the stream observer used to send the response back to the client
	 */
	@Override
	public void getTransactionOverview(
		GetTransactionOverviewRequest request,
		StreamObserver<GetTransactionOverviewResponse> responseObserver
	) {
		executeWithClientContext(
			session -> {
				final long[] catalogVersions = request
					.getCatalogVersionList()
					.stream()
					.mapToLong(it -> it)
					.toArray();
				final GetTransactionOverviewResponse.Builder builder = GetTransactionOverviewResponse.newBuilder();
				session.getCatalogVersionDescriptors(catalogVersions)
					.stream()
					.map(WriteAheadLogVersionDescriptorConverter::toGrpcTransactionOverview)
					.forEach(builder::addTransactionOverviews);

				responseObserver.onNext(builder.build());
				responseObserver.onCompleted();
			},
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * Registers a change catalog capture based on the provided request.
	 *
	 * @param request          The gRPC request containing the details for the change catalog capture to be registered.
	 * @param responseObserver The stream observer used to send the response of the operation.
	 */
	@Override
	public void registerChangeCatalogCapture(
		GrpcRegisterChangeCatalogCaptureRequest request,
		StreamObserver<GrpcRegisterChangeCatalogCaptureResponse> responseObserver
	) {
		final ServerCallStreamObserver<GrpcRegisterChangeCatalogCaptureResponse> serverCallObserver =
			(ServerCallStreamObserver<GrpcRegisterChangeCatalogCaptureResponse>) responseObserver;
		final ServiceRequestContext serviceRequestContext = ServiceRequestContext.current();

		// Construct the subscriber synchronously on the service-method thread so the transport
		// lifecycle handlers can bind directly to it — gRPC's ServerCallStreamObserverImpl
		// rejects setOnCancelHandler/setOnCloseHandler if called after the service method
		// returns (which is what happens on the worker thread that executeWithClientContext
		// dispatches to). The session is available synchronously here via the gRPC
		// Context.Key set by ServerSessionInterceptor, so we can obtain the catalog name
		// without entering the async block.
		final EvitaInternalSessionContract session = ServerSessionInterceptor.SESSION.get();
		final String catalogName = session.getCatalogName();
		// the subscription is bound to the incarnation of the session's catalog, and so are its heartbeats: looking
		// the version up by name would report another catalog's version after a replacement and fail after
		// a rename - and the heartbeat has no error path for a failing lookup
		final ChangeCatalogCaptureSubscriber subscriber = new ChangeCatalogCaptureSubscriber(
			this.evita.getServiceExecutor(),
			catalogName,
			session.getCatalogId(),
			serverCallObserver,
			session.createLiveCatalogVersionSupplier(),
			serviceRequestContext
		);
		serverCallObserver.setOnCancelHandler(subscriber::onTransportTerminated);
		serverCallObserver.setOnCloseHandler(subscriber::onTransportTerminated);

		executeWithClientContext(
			s -> s.registerChangeCatalogCapture(
				ChangeCaptureConverter.toChangeCatalogCaptureRequest(request)
			).subscribe(subscriber),
			this.evita.getRequestExecutor(),
			responseObserver,
			this.tracingContext
		);
	}

	/**
	 * The LabelAppender class is a utility that appends a specific label to a HeadConstraint exactly once.
	 * It implements the UnaryOperator interface, taking a HeadConstraint and returning a modified version
	 * of it with the appended label.
	 *
	 * This class is designed to act in an idempotent manner, ensuring that the label is only appended
	 * the first time the apply method is called. Subsequent calls with the same instance will return
	 * the original HeadConstraint without modification.
	 */
	@SuppressWarnings("rawtypes")
	@RequiredArgsConstructor
	private static class LabelAppender implements UnaryOperator<Constraint> {
		private final Label[] labels;
		private boolean appended = false;

		@Override
		public Constraint apply(Constraint constraint) {
			if (this.appended) {
				return constraint;
			} else if (constraint instanceof HeadConstraint headConstraint) {
				this.appended = true;
				final List<HeadConstraint> constraints = new ArrayList<>(this.labels.length + 1);
				constraints.add(headConstraint);
				Arrays.stream(this.labels).filter(Objects::nonNull).forEach(constraints::add);

				// noinspection DataFlowIssue
				return head(constraints.toArray(HeadConstraint[]::new));
			} else {
				throw new UnsupportedOperationException("Cannot append labels to a non-head constraint.");
			}
		}

	}

}
