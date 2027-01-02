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

package io.evitadb.externalApi.grpc.services.interceptors;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.exception.ClosedGrpcStreamException;
import io.evitadb.externalApi.grpc.exception.StalledGrpcStreamException;
import io.evitadb.externalApi.grpc.requestResponse.ErrorInfoConverter;
import io.evitadb.externalApi.http.CancellationSupport;
import io.evitadb.utils.ExceptionUtils;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

/**
 * Centralized interceptor that handles all kinds of possible exceptions that could be emitted by evitaDB for input
 * requests in a generic way. Client-initiated cancellations (e.g., HTTP/2 RST_STREAM CANCEL) are logged at
 * DEBUG level and not treated as server errors. An interrupted worker whose request Armeria cancelled is classified
 * by the cancellation cause: a request timeout is logged at WARN, any other cause as a client cancellation, and the
 * worker proposes CANCELLED for both. Armeria closes a cancelled call itself, with the status its own exception mapping
 * gives the cancellation cause, and usually does so first; the worker's proposal reaches the client only otherwise.
 *
 * <a href="https://techdozo.dev/getting-error-handling-right-in-grpc/#-grpc-error-interceptor">Source of inspiration</a>
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@Slf4j
public class GlobalExceptionHandlerInterceptor implements ServerInterceptor {

	/**
	 * Method sends error to the client side using provided response observer the same way as it would if the exception
	 * would be thrown directly in the service implementation and handled by the interceptor.
	 *
	 * Every path that terminates a call with an exception goes through here or through the interceptor itself, so
	 * that the same exception is mapped to the same status code, error code and {@link ErrorInfo} detail - regardless
	 * of whether it was raised synchronously by the service method or delivered later to an asynchronous stream (a
	 * change capture subscription, for example). The client receives that status unless the call is already closed,
	 * which Armeria does itself when it cancels the request.
	 *
	 * No request context is consulted, so an interrupt is never attributed to a request cancellation; a worker of
	 * a cancellable request uses {@link #sendErrorToClient(ServiceRequestContext, Throwable, StreamObserver)}, which
	 * maps the same interrupt differently once its request was cancelled.
	 *
	 * @param exception exception that occurred
	 * @param responseObserver response observer to send the error to
	 */
	public static void sendErrorToClient(@Nonnull Throwable exception, @Nonnull StreamObserver<?> responseObserver) {
		sendErrorToClient(null, exception, responseObserver);
	}

	/**
	 * Sends a worker's failure to the client using the Armeria context captured when the work was submitted, because
	 * the worker thread does not carry it.
	 *
	 * With the context, an interrupt (an `InterruptedException` anywhere in the cause chain) of a request Armeria
	 * cancelled is classified by the cancellation cause: a request timeout is answered with CANCELLED and logged at
	 * WARN, any other cause with CANCELLED at DEBUG. An interrupt of a live request is classified like any other
	 * failure. The status sent here reaches the client only while the call is still open: Armeria usually closes a
	 * cancelled call itself before the interrupted worker gets here - with the status its own exception mapping gives
	 * the cancellation cause, CANCELLED for a timeout or a closed stream - and then drops this close, so only the log
	 * entry remains.
	 *
	 * @param ctx the request context, or null when there is none - then no interrupt is attributed to a cancellation
	 * @param exception the worker failure
	 * @param responseObserver observer receiving the error status
	 */
	public static void sendErrorToClient(
		@Nullable ServiceRequestContext ctx, @Nonnull Throwable exception, @Nonnull StreamObserver<?> responseObserver
	) {
		final com.google.rpc.Status errorStatus = createErrorStatus(ctx, exception);
		final StatusRuntimeException statusRuntimeException = StatusProto.toStatusRuntimeException(errorStatus);
		final Metadata newHeaders = statusRuntimeException.getTrailers();
		final Status newStatus = Status.fromThrowable(statusRuntimeException).withCause(exception);
		responseObserver.onError(newStatus.asRuntimeException(newHeaders));
	}

	/**
	 * Method creates unified error status for the client side. With a context, an interrupt of a request Armeria
	 * cancelled is classified by the cancellation cause rather than as an internal error, see
	 * {@link #sendErrorToClient(ServiceRequestContext, Throwable, StreamObserver)}.
	 *
	 * @param ctx the request context, if available
	 * @param exception exception that occurred
	 * @return unified error status
	 */
	@Nonnull
	private static com.google.rpc.Status createErrorStatus(
		@Nullable ServiceRequestContext ctx, @Nonnull Throwable exception
	) {
		if (exception instanceof CompletionException completionException) {
			return createErrorStatus(ctx, completionException.getCause());
		}

		final Throwable cancellationCause = CancellationSupport.getCancellationCauseForInterrupt(ctx, exception);
		final com.google.rpc.Status rpcStatus;

		if (cancellationCause instanceof RequestTimeoutException) {
			// Armeria closes a timed-out call itself with CANCELLED (its default gRPC exception mapping), usually
			// before the interrupted worker gets here; the worker proposes the same status so both closes agree
			log.warn("gRPC request timed out: {}", exception.getMessage());

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.CANCELLED.value())
				.build();
		} else if (cancellationCause != null || isClientCancellation(exception)) {
			log.debug("Client cancelled gRPC call: {}", exception.getMessage());

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.CANCELLED.value())
				.build();
		} else if (exception instanceof StalledGrpcStreamException stalledStream) {
			// the client kept the stream open but stopped reading it - a network/consumer condition
			// rather than a server fault, so it is logged at WARN and given a status the client can
			// actually distinguish from a server error
			log.warn("Abandoning stalled gRPC response stream: {}", stalledStream.getMessage());

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.DEADLINE_EXCEEDED.value())
				.setMessage(stalledStream.getErrorCode() + ": " + stalledStream.getPublicMessage())
				.build();
		} else if (exception instanceof EvitaInvalidUsageException invalidUsageException) {
			if (log.isDebugEnabled()) {
				log.debug("Invalid usage exception gRPC call: " + exception.getMessage(), exception);
			}

			// the metadata carries the fields of the exceptions a client can rebuild as themselves - empty for all
			// others, which travel as error code and message only
			final ErrorInfo errorInfo = ErrorInfo.newBuilder()
				.setReason(invalidUsageException.getErrorCode() + ": " + invalidUsageException.getPublicMessage())
				.setDomain(invalidUsageException.getClass().getSimpleName())
				.putAllMetadata(ErrorInfoConverter.toErrorInfoMetadata(invalidUsageException))
				.build();

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.INVALID_ARGUMENT.value())
				.setMessage(invalidUsageException.getErrorCode() + ": " + invalidUsageException.getPublicMessage())
				.addDetails(Any.pack(errorInfo))
				.build();
		} else if (exception instanceof EvitaInternalError internalError) {
			log.error("Internal error occurred during processing of gRPC call: " + exception.getMessage(), exception);

			final ErrorInfo errorInfo = ErrorInfo.newBuilder()
				.setReason(internalError.getErrorCode() + ": " + internalError.getPublicMessage())
				.setDomain(internalError.getClass().getSimpleName())
				.build();

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.INTERNAL.value())
				.setMessage(internalError.getErrorCode() + ": " + internalError.getPublicMessage())
				.addDetails(Any.pack(errorInfo))
				.build();
		} else {
			log.error("Internal error occurred during processing of gRPC call: " + exception.getMessage(), exception);

			rpcStatus = com.google.rpc.Status.newBuilder()
				.setCode(Code.INTERNAL.value())
				.build();
		}
		return rpcStatus;
	}

	@Override
	public <T, R> ServerCall.Listener<T> interceptCall(
		ServerCall<T, R> serverCall, Metadata headers, ServerCallHandler<T, R> serverCallHandler) {
		ServerCall.Listener<T> delegate = serverCallHandler.startCall(serverCall, headers);
		return new ExceptionHandler<>(delegate, serverCall);
	}

	/**
	 * Checks whether the given exception represents a client-initiated cancellation
	 * (e.g., HTTP/2 RST_STREAM CANCEL or CompletableFuture cancellation).
	 *
	 * Also recognises {@link ClosedGrpcStreamException}, our typed wrapper around
	 * gRPC's stream-already-closed `IllegalStateException` — raised when our
	 * callback tries to push onto a stream whose `cancelled` flag was already
	 * set by an incoming client cancel. That is a benign race, not a server bug.
	 *
	 * @param exception the exception to check
	 * @return true if the exception indicates client cancellation
	 */
	private static boolean isClientCancellation(@Nonnull Throwable exception) {
		return ExceptionUtils.causeChainContains(exception, ClosedStreamException.class)
			|| ExceptionUtils.causeChainContains(exception, CancellationException.class)
			|| ExceptionUtils.causeChainContains(exception, ClosedGrpcStreamException.class);
	}

	private static class ExceptionHandler<T, R> extends ForwardingServerCallListener.SimpleForwardingServerCallListener<T> {
		private final ServerCall<T, R> delegate;

		ExceptionHandler(@Nonnull ServerCall.Listener<T> listener, @Nonnull ServerCall<T, R> serverCall) {
			super(listener);
			this.delegate = serverCall;
		}

		@Override
		public void onHalfClose() {
			try {
				super.onHalfClose();
			} catch (EvitaInvalidUsageException ex) {
				// log as debug, the problem is probably on the client side
				log.debug("Exception occurred during processing of gRPC call", ex);
				handleException(ex, this.delegate);
				throw ex;
			} catch (RuntimeException ex) {
				if (isClientCancellation(ex)) {
					// client cancelled the request — not a server error
					log.debug("Client cancelled gRPC call during processing", ex);
				} else {
					// we're responsible for logging the exception here
					log.error("Exception occurred during processing of gRPC call", ex);
				}
				handleException(ex, this.delegate);
				throw ex;
			}
		}

		/**
		 * Closes the call with a status derived from the escaping exception.
		 *
		 * The guard is deliberately {@link ServerCall#isCancelled()} and not {@link ServerCall#isReady()}:
		 * readiness answers "can the transport accept another message right now", which is false whenever
		 * a message is still in flight — a state that has nothing to do with whether the call can still be
		 * closed. It only ever read as an open/closed test because the decorator underneath returned an
		 * unconditional `true` (see `ObservabilityInterceptor`); once readiness became real, using it here
		 * would silently swallow the error status for any RPC that had already sent data, leaving the
		 * client hanging on a stream that is never closed. A cancelled call, on the other hand, is genuinely
		 * past closing — the client is gone and gRPC has already terminated the stream.
		 *
		 * @param exception  the exception that escaped the service method
		 * @param serverCall the call to close
		 */
		private void handleException(@Nonnull RuntimeException exception, @Nonnull ServerCall<T, R> serverCall) {
			if (!serverCall.isCancelled()) {
				final com.google.rpc.Status rpcStatus = createErrorStatus(null, exception);

				final StatusRuntimeException statusRuntimeException = StatusProto.toStatusRuntimeException(rpcStatus);
				final Metadata newHeaders = statusRuntimeException.getTrailers();
				final Status newStatus = Status.fromThrowable(statusRuntimeException).withCause(exception);
				serverCall.close(newStatus, newHeaders);
			}
		}
	}

}
