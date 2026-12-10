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

package io.evitadb.externalApi.grpc;

import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.ClientFactoryBuilder;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import com.linecorp.armeria.client.grpc.GrpcClients;
import com.linecorp.armeria.common.grpc.GrpcSerializationFormats;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.externalApi.configuration.AbstractApiOptions;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.CertificateOptions;
import io.evitadb.externalApi.configuration.TlsMode;
import io.evitadb.externalApi.grpc.certificate.ClientCertificateManager;
import io.evitadb.externalApi.grpc.configuration.GrpcOptions;
import io.evitadb.externalApi.http.ExternalApiServer;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.utils.Assert;
import io.grpc.ClientInterceptor;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Builds Armeria gRPC clients for tests against a running server's gRPC endpoint. Nothing is cached: every transport
 * is created on request, and the `getBuilder` overloads differ in who owns it.
 *
 * @author Tomáš Pozler, 2022
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TestGrpcClientBuilderCreator {

	/**
	 * Configures a gRPC builder on a transport created for this call alone. Nothing exposes or closes that
	 * transport; a test that must release it creates one with {@link #createClientFactory(ExternalApiServer)} and
	 * passes it to {@link #getBuilder(ClientSessionInterceptor, ExternalApiServer, ClientFactory)}.
	 *
	 * @param interceptor       instance of {@link ClientInterceptor} for passing metadata containing session information
	 * @param externalApiServer where gRPC service listens on
	 */
	@Nonnull
	public static GrpcClientBuilder getBuilder(@Nonnull ClientSessionInterceptor interceptor, @Nonnull ExternalApiServer externalApiServer) {
		return getBuilder(interceptor, externalApiServer, createClientFactory(externalApiServer));
	}

	/**
	 * Creates a transport for the server's gRPC endpoint, using TLS unless the endpoint forces plain text. When the
	 * server generates self-signed certificates the system endpoint must be open, because a TLS transport downloads
	 * them from it. The caller owns the factory and must close it; builders sharing it never do.
	 */
	@Nonnull
	public static ClientFactory createClientFactory(@Nonnull ExternalApiServer externalApiServer) {
		final ApiOptions apiOptions = externalApiServer.getApiOptions();
		final CertificateOptions certificate = apiOptions.certificate();
		final ClientCertificateManager.Builder builder = new ClientCertificateManager.Builder()
			.certificateClientFolderPath(Path.of(externalApiServer.getApiOptions().certificate().folderPath()));
		if (certificate.generateAndUseSelfSigned()) {
			final AbstractApiOptions systemEndpoint = apiOptions.getEndpointConfiguration(SystemProvider.CODE);
			Assert.notNull(systemEndpoint, "System endpoint is not enabled!");
			builder.useGeneratedCertificate(true, systemEndpoint.getHost()[0].hostAddress(), systemEndpoint.getHost()[0].port());
		}

		final GrpcOptions grpcConfig = apiOptions.getEndpointConfiguration(GrpcProvider.CODE);

		// The connect timeout also covers TLS negotiation under concurrent functional-test load.
		ClientFactoryBuilder clientFactoryBuilder = ClientFactory.builder()
			.connectTimeout(Duration.ofSeconds(30))
			.useHttp1Pipelining(true)
			.idleTimeoutMillis(100000, true)
			.maxNumRequestsPerConnection(1000)
			.maxNumEventLoopsPerEndpoint(10);

		if (grpcConfig.getTlsMode() != TlsMode.FORCE_NO_TLS) {
			clientFactoryBuilder = builder.build().buildClientSslContext(null, clientFactoryBuilder);
		}
		return clientFactoryBuilder.build();
	}

	/**
	 * Configures a gRPC builder on the caller's transport without taking ownership of it: the caller closes the
	 * factory once no client built from this builder is in use any more.
	 */
	@Nonnull
	public static GrpcClientBuilder getBuilder(
		@Nonnull ClientSessionInterceptor interceptor,
		@Nonnull ExternalApiServer externalApiServer,
		@Nonnull ClientFactory clientFactory
	) {
		final GrpcOptions grpcConfig = externalApiServer.getApiOptions().getEndpointConfiguration(GrpcProvider.CODE);
		final int grpcPort = grpcConfig.getHost()[0].port();
		final String uriScheme = grpcConfig.getTlsMode() == TlsMode.FORCE_NO_TLS ? "http" : "https";
		return GrpcClients.builder(uriScheme + "://" + "localhost:" + grpcPort + "/")
			.factory(clientFactory)
			.serializationFormat(GrpcSerializationFormats.PROTO)
			.responseTimeoutMillis(100000)
			.intercept(interceptor);
	}

}
