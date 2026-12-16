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

package io.evitadb.externalApi.grpc.services.interceptors;

import io.evitadb.api.EvitaContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.SessionNotFoundException;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.constants.GrpcHeaders;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.UUIDUtil;
import io.evitadb.utils.VersionUtils.SemVer;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Metadata;
import io.grpc.Metadata.Key;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Optional;
import java.util.Set;

import static io.evitadb.externalApi.grpc.constants.GrpcHeaders.METADATA_HEADER;
import static io.evitadb.externalApi.grpc.constants.GrpcHeaders.METHOD_NAME_HEADER;
import static io.evitadb.externalApi.grpc.constants.GrpcHeaders.SESSION_ID_HEADER;

/**
 * This class is used to intercept calls to gRPC services by setting a session to
 * the call. If no session is specified by its type and sessionId on a non-opened endpoint, then an unauthenticated
 * status will be returned to the client.
 *
 * The check is **default-deny**: a method requires a session unless it was exempted in the static
 * initializer below. Whether a method belongs there is not a judgement call - it follows from the
 * helper the service implementation uses:
 *
 * - `EvitaService.executeWithClientContext(Runnable, …)` operates directly on the {@link Evita}
 *   instance and never reads {@link #SESSION}, so those methods **must** be exempted or they are
 *   unreachable without a session
 * - `EvitaSessionService.executeWithClientContext(Consumer, …)` hands {@link #SESSION} to the
 *   lambda, so those methods **must not** be exempted - they would receive a `null` session
 *
 * Prefer the `<service>/*` wildcard for a service whose methods all fall in the first group;
 * a per-method list means every future method of that service starts out broken with
 * a {@link Status#UNAUTHENTICATED} that misleadingly reports a terminated session.
 *
 * @author Tomáš Pozler, 2022
 */
@RequiredArgsConstructor
public class ServerSessionInterceptor implements ServerInterceptor {
	/**
	 * Fully qualified gRPC method names (`<service>/<method>`) that may be called without an
	 * active session.
	 */
	private static final Set<String> ENDPOINTS_NOT_REQUIRING_SESSION = CollectionUtils.createHashSet(8);
	/**
	 * gRPC service names whose **every** method may be called without an active session -
	 * registered through the `<service>/*` wildcard form.
	 */
	private static final Set<String> SERVICES_NOT_REQUIRING_SESSION = CollectionUtils.createHashSet(4);
	public static final String METADATA_CAUSE = "cause";

	static {
		// whole services that never touch a session - each of their methods operates directly on
		// the Evita instance through the `Runnable` flavour of
		// `EvitaService.executeWithClientContext`, which never reads `SESSION`
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaService/*");
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaManagementService/*");

		// individual session endpoints - the session might be already closed, same behaviour as
		// server session
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaSessionService/Close");
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaSessionService/CloseWithProgress");
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaSessionService/GoLiveAndClose");
		registerEndpointNotRequiringSession("io.evitadb.externalApi.grpc.generated.EvitaSessionService/GoLiveAndCloseWithProgress");
	}

	/**
	 * Context that holds current {@link EvitaSessionContract} session.
	 */
	public static final Context.Key<EvitaInternalSessionContract> SESSION = Context.key(SESSION_ID_HEADER);
	public static final Context.Key<Metadata> METADATA = Context.key(METADATA_HEADER);

	/**
	 * Reference to the {@link EvitaContract} instance.
	 */
	private final Evita evita;

	/**
	 * Retrieves the client version from the metadata of the current gRPC call.
	 *
	 * No server path depends on the client version at the moment. The accessor stays because the Java client sends
	 * its version with every call, and a rule that serves older clients differently starts here.
	 *
	 * @return the version the client declared, or an empty {@link Optional} when the call carries no metadata or
	 *         the client sent no version
	 */
	@Nonnull
	public static Optional<SemVer> getClientVersion() {
		final Metadata metadata = ServerSessionInterceptor.METADATA.get();
		return metadata == null ? Optional.empty() : GrpcHeaders.getClientVersion(metadata);
	}

	/**
	 * This method is intercepting calls to gRPC services. If client provided session type and sessionId in metadata, an attempt
	 * for getting matching session will occur. If session is not found and is required by endpoint, then
	 * unauthenticated status will be returned to the client.
	 * If session is found or endpoint doesn't need one, the requested method will be executed within context with the
	 * found session set as the context session (if required and found).
	 *
	 * @param serverCall        original call
	 * @param metadata          metadata of the call
	 * @param serverCallHandler handler of the call
	 * @return server call handler or unauthenticated status if session is not found
	 */
	@Override
	public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> serverCall, Metadata metadata, ServerCallHandler<ReqT, RespT> serverCallHandler) {
		if ("grpc.reflection.v1alpha.ServerReflection".equals(serverCall.getMethodDescriptor().getServiceName())) {
			return serverCallHandler.startCall(serverCall, metadata);
		}

		// initialize method name header
		final String bareMethodName = serverCall.getMethodDescriptor().getBareMethodName();
		if (bareMethodName != null) {
			metadata.put(
				Metadata.Key.of(METHOD_NAME_HEADER, Metadata.ASCII_STRING_MARSHALLER),
				bareMethodName
			);
		}

		final Metadata.Key<String> sessionMetadata = Metadata.Key.of(SESSION_ID_HEADER, Metadata.ASCII_STRING_MARSHALLER);
		final String sessionId = metadata.get(sessionMetadata);
		final Optional<EvitaInternalSessionContract> activeSession = resolveActiveSession(sessionId);
		if (activeSession.isEmpty() && isEndpointRequiresSession(serverCall)) {
			final Status status = Status.UNAUTHENTICATED
				.withCause(new SessionNotFoundException("Your session is either not set or is not active."))
				.withDescription("Your session (session id: " + sessionId + ") is either not set or is not active.");
			Metadata trailers = new Metadata();
			trailers.put(Key.of(METADATA_CAUSE, Metadata.ASCII_STRING_MARSHALLER), "sessionNotFound");
			serverCall.sendHeaders(trailers);
			serverCall.close(status, trailers);
			return new ServerCall.Listener<>() {};
		}

		Context context = Context.current().withValue(METADATA, metadata);

		if (activeSession.isPresent()) {
			context = context.withValue(SESSION, activeSession.get());
		}
		return Contexts.interceptCall(context, serverCall, metadata, serverCallHandler);
	}

	/**
	 * Resolves and retrieves the active session associated with the provided session ID.
	 *
	 * The method attempts to fetch a session by its ID and verifies if the session is active
	 * and compatible with the {@link EvitaInternalSessionContract} interface. If the session
	 * ID is null, or the session is not active or incompatible, an empty {@link Optional} is returned.
	 *
	 * @param sessionId the session ID as a {@link String}; can be null
	 * @return an {@link Optional} containing the active {@link EvitaInternalSessionContract}
	 *         if a valid active session exists for the provided ID, or an empty {@link Optional} otherwise
	 */
	@Nonnull
	private Optional<EvitaInternalSessionContract> resolveActiveSession(@Nullable String sessionId) {
		if (sessionId == null) {
			return Optional.empty();
		}
		return this.evita.getSessionById(UUIDUtil.uuid(sessionId))
			.map(session -> {
				if (!session.isActive()) {
					return null;
				}
				if (!(session instanceof EvitaInternalSessionContract)) {
					return null;
				}
				return (EvitaInternalSessionContract) session;
			});
	}

	/**
	 * Checks if the endpoint corresponding to the provided gRPC server call requires a session.
	 *
	 * An endpoint does not require a session when its whole service was exempted by the
	 * `<service>/*` wildcard, or when the endpoint itself was registered by its fully qualified
	 * name. Anything else requires a session - the default is deliberately restrictive, so a newly
	 * added session-scoped method is safe from the moment it exists.
	 *
	 * @param serverCall the gRPC server call being checked; must not be null
	 * @return true if the endpoint requires a session; false otherwise
	 */
	private static <ReqT, RespT> boolean isEndpointRequiresSession(@Nonnull ServerCall<ReqT, RespT> serverCall) {
		final MethodDescriptor<ReqT, RespT> methodDescriptor = serverCall.getMethodDescriptor();
		final String serviceName = methodDescriptor.getServiceName();
		if (serviceName != null && SERVICES_NOT_REQUIRING_SESSION.contains(serviceName)) {
			return false;
		}
		return !ENDPOINTS_NOT_REQUIRING_SESSION.contains(methodDescriptor.getFullMethodName());
	}

	/**
	 * Registers an endpoint - or an entire service - as callable without an active session.
	 *
	 * Two forms are accepted:
	 *
	 * - `<service>/<method>` - exempts the single named method
	 * - `<service>/*` - exempts **every** method of the service; use it for services whose methods
	 *   never read {@link #SESSION} (i.e. those built on the `Runnable` flavour of
	 *   `EvitaService.executeWithClientContext`), so that methods added later are covered
	 *   automatically instead of failing with {@link Status#UNAUTHENTICATED} until someone
	 *   remembers to extend this list
	 *
	 * @param pattern the endpoint or service pattern to exempt, must not be null
	 * @throws GenericEvitaInternalError when the pattern uses an unsupported wildcard form
	 */
	private static void registerEndpointNotRequiringSession(@Nonnull String pattern) {
		final int wildcardPosition = pattern.indexOf('*');
		if (wildcardPosition < 0) {
			ENDPOINTS_NOT_REQUIRING_SESSION.add(pattern);
		} else if (wildcardPosition == pattern.length() - 1 && pattern.endsWith("/*")) {
			SERVICES_NOT_REQUIRING_SESSION.add(pattern.substring(0, pattern.length() - 2));
		} else {
			throw new GenericEvitaInternalError(
				"Unsupported wildcard in the session exemption pattern `" + pattern + "` - only the trailing `/*` " +
					"form exempting an entire service is supported."
			);
		}
	}

}
