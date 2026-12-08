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

package io.evitadb.externalApi.observability.metric;

import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.CertificateOptions;
import io.evitadb.externalApi.http.ExternalApiProvider;
import io.evitadb.externalApi.http.ExternalApiServer;
import io.evitadb.externalApi.observability.ObservabilityProvider;
import io.evitadb.externalApi.observability.ObservabilityProviderRegistrar;
import io.evitadb.externalApi.observability.configuration.ObservabilityOptions;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.EvitaTestSupport;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.snapshots.MetricSnapshots;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import javax.annotation.Nonnull;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.OBSERVABILITY_API;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Exercises per-server Armeria metrics alongside process-wide metrics with more than one live server in the JVM.
 * Isolation prevents concurrent registration of process-wide collectors by other test fixtures.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Prometheus registry lifecycle across server restarts")
@Tag(OBSERVABILITY_API)
@Tag(OBSERVABILITY)
@Isolated
class PrometheusServerRestartTest implements EvitaTestSupport {
	/** Reserves distinct ports for both server lifetimes. */
	private static final String TEST_DIRECTORY = "prometheusServerRestartTest";

	/** Info family containing one data point per successfully constructed Armeria server. */
	private static final String BUILD_METRIC = "armeria_build";
	/** Gauge family bound once per server, before the TLS check that can refuse construction. */
	private static final String WORKERS_METRIC = "armeria_netty_worker_event_loop_workers";

	/** Each running server exports one Armeria build series and clears it on shutdown. */
	@Test
	@DisplayName("Releases each server's Armeria build series after stopping")
	void shouldReleaseArmeriaSeriesWhenServerStops() throws Exception {
		final int[] ports = getPortManager().allocatePorts(TEST_DIRECTORY, 2);
		try {
			final String directory = TEST_DIRECTORY + "First";
			final TestPaths paths = createTestPaths(directory);
			final EvitaServer server = new EvitaServer(
				getPathInTargetDirectory(directory), observabilityArguments(paths, ports[0])
			);
			final PrometheusRegistry registry;
			try {
				server.run();
				registry = server.getExternalApiServer().getPrometheusRegistry();
				assertEquals(1, countSeries(registry, BUILD_METRIC));
				assertServerLifecycle(TEST_DIRECTORY + "Second", ports[1], BUILD_METRIC);
				assertEquals(1, countSeries(registry, BUILD_METRIC));
				assertMetricsScrape(server);
			} finally {
				stopServer(server, paths);
			}
			assertEquals(0, countSeries(registry, BUILD_METRIC));
		} finally {
			getPortManager().releasePorts(TEST_DIRECTORY);
		}
	}

	/** A server whose construction fails after binding its event-loop gauges must not leave them registered. */
	@Test
	@DisplayName("Releases a failed server's event-loop series before a healthy server starts")
	void shouldReleaseEventLoopSeriesWhenConstructionFails() throws Exception {
		final int[] ports = getPortManager().allocatePorts(TEST_DIRECTORY, 2);
		try {
			failServerConstruction(TEST_DIRECTORY + "Failed", ports[0]);
			assertServerLifecycle(TEST_DIRECTORY + "Healthy", ports[1], WORKERS_METRIC);
		} finally {
			getPortManager().releasePorts(TEST_DIRECTORY);
		}
	}

	/** Counts the data points for the named family in the supplied scrape registry. */
	private static int countSeries(@Nonnull PrometheusRegistry registry, @Nonnull String metricName) {
		final MetricSnapshots snapshots = registry.scrape(metricName::equals);
		return snapshots.stream().mapToInt(snapshot -> snapshot.getDataPoints().size()).sum();
	}

	/**
	 * Boots a server whose only endpoint requires TLS in custom certificate mode with no certificate configured. The
	 * construction is refused by the TLS check in `ExternalApiServer#configureArmeria`, which runs after the meter
	 * registry has been created and the event-loop gauges bound to it.
	 */
	private void failServerConstruction(@Nonnull String directory, int port) {
		final TestPaths paths = createTestPaths(directory);
		final String address = "localhost:" + port;
		final ApiOptions options = ApiOptions.builder()
			.certificate(CertificateOptions.builder().generateAndUseSelfSigned(false).build())
			.enable(ObservabilityProvider.CODE, new ObservabilityOptions(
				true, address, address, "FORCE_TLS", null, null, null, null, null, null, null, null
			))
			.build();
		final AtomicReference<PrometheusRegistry> failedRegistry = new AtomicReference<>();
		final ObservabilityProviderRegistrar registrar = new ObservabilityProviderRegistrar() {
			@Nonnull
			@Override
			public ExternalApiProvider<ObservabilityOptions> register(
				@Nonnull Evita evita,
				@Nonnull ExternalApiServer server,
				@Nonnull ApiOptions apiOptions,
				@Nonnull ObservabilityOptions observabilityOptions
			) {
				failedRegistry.set(server.getPrometheusRegistry());
				return super.register(evita, server, apiOptions, observabilityOptions);
			}
		};
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build(), false, null, null, false)) {
			final EvitaInvalidUsageException failure = assertThrows(
				EvitaInvalidUsageException.class, () -> new ExternalApiServer(evita, options, List.of(registrar))
			);
			assertEquals(
				"Certificate path must be set when at least one endpoint requires TLS.", failure.getMessage(),
				"The construction must fail at the TLS check that follows the meter registry creation"
			);
			assertNotNull(failedRegistry.get(), "The server must register its observability provider before failing");
			assertEquals(
				0, countSeries(failedRegistry.get(), WORKERS_METRIC),
				"Failed construction must release its worker event-loop series"
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Builds the arguments of a server running only the observability endpoint on the given port. */
	@Nonnull
	private static Map<String, String> observabilityArguments(@Nonnull TestPaths paths, int port) {
		final Map<String, String> arguments = createHashMap(16);
		arguments.put("storage.storageDirectory", paths.storage().toString());
		arguments.put("storage.workDirectory", paths.work().toString());
		arguments.put("export.fileSystem.directory", paths.export().toString());
		arguments.put("cache.enabled", "false");
		arguments.put("api.requestTimeoutInMillis", "10K");
		arguments.put("api.certificate.folderPath", paths.work().resolve("certificates").toString());
		ExternalApiServer.gatherExternalApiProviders().forEach(registrar -> arguments.put(
			"api.endpoints." + registrar.getExternalApiCode() + ".enabled",
			Boolean.toString(ObservabilityProvider.CODE.equals(registrar.getExternalApiCode()))
		));
		arguments.put("api.endpoints.observability.host", "localhost:" + port);
		arguments.put("api.endpoints.observability.exposeOn", "localhost:" + port);
		arguments.put("api.endpoints.observability.tlsMode", "FORCE_NO_TLS");
		return arguments;
	}

	/**
	 * Starts only observability, scrapes its metrics, then verifies that its series is removed on shutdown.
	 */
	private void assertServerLifecycle(
		@Nonnull String directory, int port, @Nonnull String metricName
	) throws Exception {
		final TestPaths paths = createTestPaths(directory);
		final Map<String, String> arguments = observabilityArguments(paths, port);
		final EvitaServer server = new EvitaServer(getPathInTargetDirectory(directory), arguments);
		final PrometheusRegistry registry;
		try {
			server.run();
			registry = server.getExternalApiServer().getPrometheusRegistry();
			assertEquals(
				1, countSeries(registry, metricName), directory + " must expose one " + metricName + " series"
			);
			assertMetricsScrape(server);
		} finally {
			stopServer(server, paths);
		}
		assertEquals(0, countSeries(registry, metricName), directory + " must release its " + metricName + " series");
	}

	/** Stops the server, closes its engine, and removes its test directories. */
	private void stopServer(@Nonnull EvitaServer server, @Nonnull TestPaths paths) throws Exception {
		final Evita evita = server.getEvita();
		try {
			server.stop().get(30, TimeUnit.SECONDS);
		} finally {
			if (evita != null) {
				evita.close();
			}
			cleanupTestPaths(paths);
		}
	}

	/** Verifies that an unfiltered scrape includes both server and process build metrics exactly once. */
	private static void assertMetricsScrape(@Nonnull EvitaServer server) throws Exception {
		final ObservabilityProvider provider = server.getExternalApiServer()
			.getExternalApiProviderByCode(ObservabilityProvider.CODE);
		assertNotNull(provider);
		final String metricsUrl = provider.getConfiguration().getBaseUrls()[0] + "metrics";
		try (final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
			final HttpResponse<String> response = client.send(
				HttpRequest.newBuilder(URI.create(metricsUrl)).timeout(Duration.ofSeconds(30))
					.header("Accept", "text/plain").GET().build(),
				HttpResponse.BodyHandlers.ofString()
			);
			assertEquals(200, response.statusCode(), "The unfiltered scrape must succeed");
			assertEquals(
				1L, response.body().lines().filter(line -> line.startsWith("io_evitadb_build_info{")).count(),
				"The scrape must contain the process-wide evitaDB build series"
			);
			assertEquals(
				1L, response.body().lines().filter(line -> line.startsWith("armeria_build_info{")).count(),
				"The scrape must contain only this server's Armeria build series"
			);
		}
	}
}
