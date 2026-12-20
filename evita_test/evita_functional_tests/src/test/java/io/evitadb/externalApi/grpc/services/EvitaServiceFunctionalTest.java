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

package io.evitadb.externalApi.grpc.services;

import com.google.protobuf.Empty;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.core.Evita;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.driver.interceptor.ClientSessionInterceptor.SessionIdHolder;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc.EvitaServiceBlockingStub;
import io.evitadb.externalApi.grpc.testUtils.TestDataProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.OnDataSetTearDown;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.VersionUtils.SemVer;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.QUERY;

@DisplayName("EvitaService gRPC functional test")
@ExtendWith(EvitaParameterResolver.class)
@Slf4j
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
class EvitaServiceFunctionalTest {
	private static final String GRPC_THOUSAND_PRODUCTS = "EvitaServiceFunctionalTest";
	private static final String DUMMY_CATALOG = "dummy-catalog";

	@DataSet(value = GRPC_THOUSAND_PRODUCTS, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false, destroyAfterClass = true)
	DataCarrier setUp(Evita evita, EvitaServer evitaServer) {
		final GrpcClientBuilder clientBuilder = TestGrpcClientBuilderCreator.getBuilder(
			new ClientSessionInterceptor(
				EvitaClientConfiguration.builder().build().clientId(),
				new SemVer(2025, 4)
			),
			evitaServer.getExternalApiServer()
		);
		final List<SealedEntity> entities = new TestDataProvider().generateEntities(evita, 10);
		return new DataCarrier(
			"entities", entities,
			"clientBuilder", clientBuilder
		);
	}

	@OnDataSetTearDown(GRPC_THOUSAND_PRODUCTS)
	void onDataSetTearDown(GrpcClientBuilder grpcClientBuilder) {

	}

	@AfterEach
	public void afterEach() {
		SessionIdHolder.reset();
	}

	/**
	 * Uses an enum number unknown to this server, as a client generated from a newer protobuf definition could.
	 *
	 * @param clientBuilder the builder for clients connected to the server
	 */
	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("An unknown change capture content value is an invalid argument")
	void shouldRefuseChangeCaptureWhenContentEnumIsUnknown(@Nonnull GrpcClientBuilder clientBuilder) {
		final EvitaServiceBlockingStub service = clientBuilder.build(EvitaServiceBlockingStub.class);
		final StatusRuntimeException failure = assertThrows(
			StatusRuntimeException.class, () -> service.registerSystemChangeCapture(
				GrpcRegisterSystemChangeCaptureRequest.newBuilder().setContentValue(99).build()
			).hasNext()
		);
		assertEquals(Code.INVALID_ARGUMENT, failure.getStatus().getCode());
	}

	/**
	 * Sends a system capture criterion with an area number unknown to the server.
	 *
	 * @param clientBuilder the builder for clients connected to the server
	 */
	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("An unknown system capture area is an invalid argument")
	void shouldRefuseChangeCaptureWhenAreaEnumIsUnknown(@Nonnull GrpcClientBuilder clientBuilder) {
		final EvitaServiceBlockingStub service = clientBuilder.build(EvitaServiceBlockingStub.class);
		final StatusRuntimeException failure = assertThrows(
			StatusRuntimeException.class, () -> service.registerSystemChangeCapture(
				GrpcRegisterSystemChangeCaptureRequest.newBuilder()
					.addCriteria(GrpcChangeSystemCaptureCriteria.newBuilder().setAreaValue(99))
					.build()
			).hasNext()
		);
		assertEquals(Code.INVALID_ARGUMENT, failure.getStatus().getCode());
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should throw an exception when sending non-existent catalog as parameter")
	void shouldThrowWhenAskingForNonExistingCatalog(GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		assertThrows(
			StatusRuntimeException.class,
			() -> evitaBlockingStub.createReadOnlySession(GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName("non-existing-catalog")
				.build()
			)
		);
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should return sessionId when sending existing catalog as parameter")
	void shouldReturnSessionIdWhenExistingCatalogPassed(GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		final AtomicReference<GrpcEvitaSessionResponse> response = new AtomicReference<>();

		final Executable executable = () ->
			response.set(evitaBlockingStub.createReadOnlySession(GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.build()));

		assertDoesNotThrow(executable);

		assertNotNull(response.get().getSessionId());
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should get each time new session when asked")
	void shouldEachTimeGetNewReadOnlySession(GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		final AtomicReference<GrpcEvitaSessionResponse> response = new AtomicReference<>();

		final Executable executable = () ->
			response.set(evitaBlockingStub.createReadOnlySession(GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.build()));

		assertDoesNotThrow(executable);
		assertNotNull(response.get().getSessionId());
		assertEquals(GrpcSessionType.READ_ONLY, response.get().getSessionType());

		final String sessionId1 = response.get().getSessionId();

		assertDoesNotThrow(executable);
		assertNotNull(response.get().getSessionId());
		assertEquals(GrpcSessionType.READ_ONLY, response.get().getSessionType());

		final String sessionId2 = response.get().getSessionId();

		assertNotEquals(sessionId1, sessionId2);
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should return sessionId of ReadWrite session when sending existing catalog as parameter")
	void shouldReturnSessionIdOfReadWriteSessionWhenExistingCatalogPassed(GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		final AtomicReference<GrpcEvitaSessionResponse> response = new AtomicReference<>();

		final Executable executable = () ->
			response.set(evitaBlockingStub.createReadWriteSession(GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.build()));

		assertDoesNotThrow(executable);

		assertNotNull(response.get().getSessionId());
		assertEquals(GrpcSessionType.READ_WRITE, response.get().getSessionType());
	}

	/**
	 * Compares the session creation response with the version pair exposed by the embedded session.
	 *
	 * @param readWrite whether to request a read-write session
	 * @param evita embedded database behind the service
	 * @param clientBuilder builder for stubs connected to the service
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Session creation reports both catalog versions")
	void shouldReportOpeningVersionsWhenSessionIsCreated(
		boolean readWrite, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
	) {
		final EvitaServiceBlockingStub service = clientBuilder.build(EvitaServiceBlockingStub.class);
		final GrpcEvitaSessionRequest request = GrpcEvitaSessionRequest.newBuilder()
			.setCatalogName(TEST_CATALOG)
			.build();
		final GrpcEvitaSessionResponse response = readWrite ?
			service.createReadWriteSession(request) : service.createReadOnlySession(request);
		try (final EvitaSessionContract embedded = evita.createReadOnlySession(TEST_CATALOG)) {
			assertTrue(response.hasCatalogVersion());
			assertTrue(response.hasCatalogSchemaVersion());
			assertEquals(embedded.getCatalogVersion(), response.getCatalogVersion());
			assertEquals(embedded.getCatalogSchema().version(), response.getCatalogSchemaVersion());
		} finally {
			service.terminateSession(GrpcEvitaSessionTerminationRequest.newBuilder()
				.setSessionId(response.getSessionId())
				.build());
		}
	}

	@Test
	@DisplayName("Opening version fields distinguish explicit zero from legacy absence")
	void shouldDistinguishZeroOpeningVersionsFromMissingVersions() throws Exception {
		final GrpcEvitaSessionResponse legacy = GrpcEvitaSessionResponse.newBuilder()
			.setSessionId("legacy-session")
			.build();
		final GrpcEvitaSessionResponse absent = GrpcEvitaSessionResponse.parseFrom(legacy.toByteArray());
		assertFalse(absent.hasCatalogVersion());
		assertFalse(absent.hasCatalogSchemaVersion());

		final GrpcEvitaSessionResponse zero = GrpcEvitaSessionResponse.parseFrom(
			legacy.toBuilder().setCatalogVersion(0L).setCatalogSchemaVersion(0).build().toByteArray()
		);
		assertTrue(zero.hasCatalogVersion());
		assertTrue(zero.hasCatalogSchemaVersion());
		assertEquals(0L, zero.getCatalogVersion());
		assertEquals(0, zero.getCatalogSchemaVersion());
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should be able concurrently create sessions and call SessionService using correct sessions specified by its id and type from multiple threads in parallel")
	void shouldBeAbleConcurrentlyCreateSessionsAndCallSessionService(GrpcClientBuilder clientBuilder) throws Exception {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		final int numberOfThreads = 10;
		final int iterations = 100;
		final ExecutorService service = Executors.newFixedThreadPool(numberOfThreads);
		final CountDownLatch latch = new CountDownLatch(numberOfThreads);

		final AtomicReference<Exception> terminatingException = new AtomicReference<>();
		for (int i = 0; i < numberOfThreads; i++) {
			service.execute(() -> {
				try {
					for (int j = 0; j < iterations; j++) {
						final GrpcEvitaSessionResponse response = Math.random() < 0.5 ?
							evitaBlockingStub.createReadOnlySession(
								GrpcEvitaSessionRequest.newBuilder()
									.setCatalogName(TEST_CATALOG)
									.build()
							) :
							evitaBlockingStub.createReadWriteSession(
								GrpcEvitaSessionRequest.newBuilder()
									.setCatalogName(TEST_CATALOG)
									.build()
							);
						makeSessionCall(response.getSessionId(), clientBuilder);
						evitaBlockingStub.terminateSession(
							GrpcEvitaSessionTerminationRequest
								.newBuilder()
								.setSessionId(response.getSessionId())
								.build()
						);
					}
					latch.countDown();
				} catch (Exception ex) {
					terminatingException.set(ex);
					latch.countDown();
				}
			});
		}

		assertTrue(latch.await(60, TimeUnit.SECONDS), "Timeouted!");

		if (terminatingException.get() != null) {
			throw terminatingException.get();
		}
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should get each time new ReadWrite session when asked")
	void shouldEachTimeGetNewReadWriteSession(GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);

		final AtomicReference<GrpcEvitaSessionResponse> response = new AtomicReference<>();

		final Executable executable = () ->
			response.set(evitaBlockingStub.createReadWriteSession(GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.build()));

		assertDoesNotThrow(executable);
		assertNotNull(response.get().getSessionId());
		assertEquals(GrpcSessionType.READ_WRITE, response.get().getSessionType());

		final String sessionId1 = response.get().getSessionId();

		assertDoesNotThrow(executable);
		assertNotNull(response.get().getSessionId());
		assertEquals(GrpcSessionType.READ_WRITE, response.get().getSessionType());

		final String sessionId2 = response.get().getSessionId();

		assertNotEquals(sessionId1, sessionId2);
	}

	@Test
	@UseDataSet(value = GRPC_THOUSAND_PRODUCTS, destroyAfterTest = true)
	@DisplayName("Should be able to create new catalog")
	void shouldBeAbleToCreateNewCatalog(Evita evita, GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class);
		assertFalse(evita.getCatalogNames().contains(DUMMY_CATALOG));
		final GrpcDefineCatalogResponse createCatalogResponse = evitaBlockingStub.defineCatalog(
			GrpcDefineCatalogRequest.newBuilder().setCatalogName(DUMMY_CATALOG).build()
		);
		assertTrue(evita.getCatalogNames().stream().anyMatch(name -> name.equals(DUMMY_CATALOG)));
		assertTrue(createCatalogResponse.getSuccess());
		assertTrue(
			evitaBlockingStub.getCatalogNames(Empty.newBuilder().build())
				.getCatalogNamesList()
				.stream()
				.anyMatch(it -> it.equals(DUMMY_CATALOG))
		);
	}

	@Test
	@UseDataSet(value = GRPC_THOUSAND_PRODUCTS, destroyAfterTest = true)
	@DisplayName("Should be able to delete existing catalog")
	void shouldBeAbleToDeleteExisting(Evita evita, GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class);
		if (!evita.getCatalogNames().contains(DUMMY_CATALOG)) {
			assertNotNull(evita.defineCatalog(DUMMY_CATALOG));
		}
		assertTrue(evita.getCatalogNames().contains(DUMMY_CATALOG));

		final GrpcDeleteCatalogIfExistsResponse deleteCatalogResponse = evitaBlockingStub.deleteCatalogIfExists(
			GrpcDeleteCatalogIfExistsRequest.newBuilder().setCatalogName(DUMMY_CATALOG).build()
		);

		assertTrue(deleteCatalogResponse.getSuccess());
		assertFalse(evita.getCatalogNames().stream().anyMatch(name -> name.equals(DUMMY_CATALOG)));
	}

	@Test
	@UseDataSet(value = GRPC_THOUSAND_PRODUCTS, destroyAfterTest = true)
	@DisplayName("Should be able to rename catalog")
	void shouldBeAbleToRenameCatalog(Evita evita, GrpcClientBuilder clientBuilder) {
		assertFalse(evita.getCatalogNames().contains(DUMMY_CATALOG));

		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class);
		final GrpcRenameCatalogResponse renameCatalogResponse = evitaBlockingStub.renameCatalog(
			GrpcRenameCatalogRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.setNewCatalogName(DUMMY_CATALOG)
				.build()
		);

		assertTrue(renameCatalogResponse.getSuccess());
		assertFalse(evita.getCatalogNames().contains(TEST_CATALOG));
		assertTrue(evita.getCatalogNames().contains(DUMMY_CATALOG));
		assertFalse(() -> evita.queryCatalog(DUMMY_CATALOG, session -> { return session.getAllEntityTypes().isEmpty(); }));
	}

	@Test
	@UseDataSet(value = GRPC_THOUSAND_PRODUCTS, destroyAfterTest = true)
	@DisplayName("Should be able to replace catalog with a new one")
	void shouldBeAbleToReplaceCatalogWithNewOne(Evita evita, GrpcClientBuilder clientBuilder) {
		assertFalse(evita.getCatalogNames().contains(DUMMY_CATALOG));

		final EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceBlockingStub.class);
		assertNotNull(evita.defineCatalog(DUMMY_CATALOG));
		assertTrue(evita.getCatalogNames().contains(DUMMY_CATALOG));
		assertTrue(() -> evita.queryCatalog(DUMMY_CATALOG, session -> { return session.getAllEntityTypes().isEmpty(); }));

		final GrpcReplaceCatalogResponse replaceCatalogResponse = evitaBlockingStub.replaceCatalog(
			GrpcReplaceCatalogRequest.newBuilder()
				.setCatalogNameToBeReplaced(DUMMY_CATALOG)
				.setCatalogNameToBeReplacedWith(TEST_CATALOG)
				.build()
		);

		assertTrue(replaceCatalogResponse.getSuccess());
		assertFalse(evita.getCatalogNames().contains(TEST_CATALOG));
		assertTrue(evita.getCatalogNames().contains(DUMMY_CATALOG));
		assertFalse(() -> evita.queryCatalog(DUMMY_CATALOG, session -> { return session.getAllEntityTypes().isEmpty(); }));
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should not be able to delete non-existing catalog")
	void shouldNotBeAbleToDeleteNonExisting(Evita evita, GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class);
		assertFalse(evita.getCatalogNames().contains(DUMMY_CATALOG));

		final GrpcDeleteCatalogIfExistsResponse deleteCatalogResponse = evitaBlockingStub.deleteCatalogIfExists(
			GrpcDeleteCatalogIfExistsRequest.newBuilder().setCatalogName(DUMMY_CATALOG).build()
		);

		assertFalse(deleteCatalogResponse.getSuccess());
	}

	@Test
	@UseDataSet(GRPC_THOUSAND_PRODUCTS)
	@DisplayName("Should return list of available evita catalogs")
	void shouldReturnListOfEvitaCatalogs(Evita evita, GrpcClientBuilder clientBuilder) {
		final EvitaServiceGrpc.EvitaServiceBlockingStub evitaBlockingStub = clientBuilder.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class);
		final List<String> catalogNamesList = evitaBlockingStub.getCatalogNames(Empty.newBuilder().build()).getCatalogNamesList();

		assertArrayEquals(evita.getCatalogNames().toArray(), catalogNamesList.toArray());
	}

	private static void makeSessionCall(@Nonnull String sessionId, @Nonnull GrpcClientBuilder clientBuilder) {
		SessionIdHolder.setSessionId(sessionId);
		final EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub evitaSessionBlockingStub = clientBuilder.build(EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub.class);

		final AtomicReference<GrpcEntityTypesResponse> response = new AtomicReference<>();

		final Executable executable = () -> response.set(evitaSessionBlockingStub.getAllEntityTypes(Empty.newBuilder().build()));

		assertDoesNotThrow(executable);
		assertNotEquals(0, response.get().getEntityTypesCount());
	}
}
