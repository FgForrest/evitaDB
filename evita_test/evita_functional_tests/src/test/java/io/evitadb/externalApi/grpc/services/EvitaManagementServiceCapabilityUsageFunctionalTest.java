/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

import com.google.protobuf.StringValue;
import com.linecorp.armeria.client.ClientFactory;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.driver.EvitaClient;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.EvitaManagementServiceGrpc.EvitaManagementServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.GrpcSchemaCapabilityUsage;
import io.evitadb.externalApi.grpc.generated.GrpcSchemaCapabilityUsageRequest;
import io.evitadb.externalApi.grpc.generated.GrpcSchemaCapabilityUsageResponse;
import io.evitadb.externalApi.grpc.requestResponse.CatalogStatisticsConverter;
import io.evitadb.externalApi.http.ExternalApiServer;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.VersionUtils.SemVer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Locale;

import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises capability usage filtering over a gRPC call that is dispatched to a real request worker.
 */
@Tag(FULLTEXT)
@Tag(GRPC)
@Tag(MANAGEMENT)
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Management capability usage over gRPC")
class EvitaManagementServiceCapabilityUsageFunctionalTest {
	private static final String DATA_SET = "CapabilityUsageClientVersions";
	private static final String PRODUCT = "product";
	private static final String TITLE = "title";
	private static final String DESCRIPTION = "description";

	/** Declares a released capability and two searchable fields on an empty collection. */
	@DataSet(value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, useRealThreadPools = true)
	void initDataSet(@Nonnull EvitaSessionContract session) {
		session.defineEntitySchema(PRODUCT)
			.withLocale(Locale.ENGLISH)
			.withAttribute(TITLE, String.class, attr -> attr.localized().filterable().searchable())
			.withAssociatedData(DESCRIPTION, String.class, data -> data.localized().searchable())
			.updateVia(session);
	}

	/** Verifies the response the released client can decode and the full response the current client receives. */
	@Test
	@UseDataSet(DATA_SET)
	@DisplayName("Filters a 2026.3 request and preserves searchable rows for a 2027.1 snapshot")
	void shouldServeOnlySupportedRowsWhenClientDeclaresAnOlderVersion(
		@Nonnull EvitaServer server,
		@Nonnull EvitaClient client,
		@Nonnull String catalogName
	) {
		final GrpcSchemaCapabilityUsageRequest request = GrpcSchemaCapabilityUsageRequest.newBuilder()
			.setCatalogName(catalogName)
			.setEntityType(StringValue.of(PRODUCT))
			.build();
		final ExternalApiServer externalApiServer = server.getExternalApiServer();
		try (final ClientFactory factory = TestGrpcClientBuilderCreator.createClientFactory(externalApiServer)) {
			final EvitaManagementServiceBlockingStub legacyClient = TestGrpcClientBuilderCreator.getBuilder(
				new ClientSessionInterceptor(DATA_SET, SemVer.fromString("2026.3.0")), externalApiServer, factory
			).build(EvitaManagementServiceBlockingStub.class);

			final GrpcSchemaCapabilityUsageResponse legacyResponse = legacyClient.listSchemaCapabilityUsage(request);
			assertEquals(1, legacyResponse.getCapabilitiesCount(), legacyResponse::toString);
			// Check the v2026.3.0 wire numbers before running the production converter, which also knows new enums.
			final GrpcSchemaCapabilityUsage legacyRow = legacyResponse.getCapabilities(0);
			assertEquals(1, legacyRow.getElementKindValue()); // ATTRIBUTE
			assertEquals(1, legacyRow.getCapabilityValue()); // FILTERABLE
			assertEquals(TITLE, legacyRow.getElementName());
			final List<SchemaCapabilityUsageStatistics> legacyRows = assertDoesNotThrow(
				() -> CatalogStatisticsConverter.toSchemaCapabilityUsages(legacyResponse)
			);

			final EvitaManagementServiceBlockingStub currentClient = TestGrpcClientBuilderCreator.getBuilder(
				new ClientSessionInterceptor(DATA_SET, SemVer.fromString("2027.1-SNAPSHOT")), externalApiServer, factory
			).build(EvitaManagementServiceBlockingStub.class);
			final List<SchemaCapabilityUsageStatistics> currentRows =
				CatalogStatisticsConverter.toSchemaCapabilityUsages(currentClient.listSchemaCapabilityUsage(request));
			assertEquals(3, currentRows.size(), currentRows::toString);
			assertTrue(currentRows.containsAll(legacyRows));
			assertTrue(currentRows.stream().anyMatch(row -> row.elementKind() == ElementKind.ATTRIBUTE &&
				row.capability() == Capability.SEARCHABLE && row.elementName().equals(TITLE)));
			assertTrue(currentRows.stream().anyMatch(row -> row.elementKind() == ElementKind.ASSOCIATED_DATA &&
				row.capability() == Capability.SEARCHABLE && row.elementName().equals(DESCRIPTION)));
			assertEquals(currentRows, client.management().listCapabilityUsage(catalogName, PRODUCT));
		}
	}
}
