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

package io.evitadb.externalApi.http;

import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.SessionProtocol;
import com.linecorp.armeria.common.metric.MeterIdPrefix;
import com.linecorp.armeria.common.metric.MoreMeterBinders;
import com.linecorp.armeria.common.util.EventLoopGroups;
import com.linecorp.armeria.server.ClientAddressSource;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.Server;
import com.linecorp.armeria.server.ServerBuilder;
import com.linecorp.armeria.server.ServerTlsConfig;
import com.linecorp.armeria.server.encoding.DecodingService;
import com.linecorp.armeria.server.encoding.EncodingService;
import com.linecorp.armeria.server.logging.AccessLogWriter;
import com.linecorp.armeria.server.logging.LoggingService;
import io.evitadb.api.requestResponse.data.DevelopmentConstants;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.api.system.management.TaskStatusWatcher;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.api.system.ProbesMaintainer;
import io.evitadb.externalApi.api.system.ProbesProvider;
import io.evitadb.externalApi.certificate.CertificateService;
import io.evitadb.externalApi.certificate.DynamicTlsProvider;
import io.evitadb.externalApi.certificate.LoadedCertificates;
import io.evitadb.externalApi.certificate.ServerCertificateManager;
import io.evitadb.externalApi.certificate.ServerCertificateManager.CertificateType;
import io.evitadb.externalApi.configuration.AbstractApiOptions;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.ApiWithSpecificPrefix;
import io.evitadb.externalApi.configuration.CertificateOptions;
import io.evitadb.externalApi.configuration.CertificatePath;
import io.evitadb.externalApi.configuration.HostDefinition;
import io.evitadb.externalApi.configuration.TlsMode;
import io.evitadb.externalApi.http.ExternalApiProvider.HttpServiceDefinition;
import io.evitadb.externalApi.http.ExternalApiProvider.PathHandlingMode;
import io.evitadb.externalApi.http.routing.PrefixRoutingService;
import io.evitadb.externalApi.trace.TracingDecorator;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CertificateUtils;
import io.evitadb.utils.ConsoleWriter;
import io.evitadb.utils.ConsoleWriter.ConsoleColor;
import io.evitadb.utils.ConsoleWriter.ConsoleDecoration;
import io.evitadb.utils.StringUtils;
import io.micrometer.core.instrument.Clock;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.netty.channel.EventLoopGroup;
import io.netty.handler.ssl.ClientAuth;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.prometheus.metrics.model.registry.MultiCollector;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.registry.PrometheusScrapeRequest;
import io.prometheus.metrics.model.snapshots.MetricSnapshots;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.*;
import java.util.ServiceLoader.Provider;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * HTTP server of external APIs. It is responsible for starting HTTP server with all configured external API providers
 * (GraphQL, REST, ...).
 * It uses Armeria {@link Server} server under the hood and uses {@link ExternalApiProviderRegistrar} for registering
 * each external API provider to be run on this HTTP server.
 *
 * @author Lukáš Hornych, FG Forrest a.s. 2022
 */
@Slf4j
public class ExternalApiServer implements AutoCloseable {

	public static final int PADDING_START_UP = 40;
	private final Server server;
	@Getter private final ApiOptions apiOptions;
	private final Map<String, ExternalApiProvider<?>> registeredApiProviders;
	private final ProbesMaintainer probesMaintainer = new ProbesMaintainer();
	private final PrometheusRegistry prometheusRegistry = createPrometheusRegistry();
	/**
	 * Engine reference retained so that {@link #start()} can drive the second phase of the boot
	 * sequence by calling {@link Evita#scheduleInitialCatalogLoading()} once
	 * every external API provider has subscribed to the system CDC stream. The call is idempotent,
	 * so if the embedding application (e.g. `EvitaServer`) also schedules loading explicitly the
	 * second invocation is a silent no-op.
	 */
	private final Evita evita;
	/**
	 * Pushes status changes of server tasks to the subscribers of all APIs this server hosts. One instance for the
	 * whole server, closed with it.
	 */
	@Getter private final TaskStatusWatcher taskStatusWatcher;
	/**
	 * Registers this server's Armeria meters in its scrape registry.
	 */
	@Nullable
	private PrometheusMeterRegistry meterRegistry;
	private CertificateService certificateService;
	private CompletableFuture<Void> stopFuture;

	/**
	 * Creates a registry for one HTTP server and includes the process-wide collectors at scrape time.
	 * Micrometer registers the same Armeria metric families for each server in an embedded JVM.
	 *
	 * @return the new registry used to register server meters and serve Prometheus scrapes
	 */
	@Nonnull
	private static PrometheusRegistry createPrometheusRegistry() {
		final PrometheusRegistry registry = new PrometheusRegistry();
		registry.register(new MultiCollector() {
			@Override
			public MetricSnapshots collect() {
				return PrometheusRegistry.defaultRegistry.scrape();
			}

			@Override
			public MetricSnapshots collect(PrometheusScrapeRequest request) {
				return PrometheusRegistry.defaultRegistry.scrape(request);
			}

			@Override
			public MetricSnapshots collect(Predicate<String> includedNames, @Nullable PrometheusScrapeRequest request) {
				return PrometheusRegistry.defaultRegistry.scrape(includedNames, request);
			}
		});
		return registry;
	}

	/**
	 * Finds all implementations of {@link ExternalApiProviderRegistrar} using {@link ServiceLoader} from the classpath.
	 */
	@SuppressWarnings("rawtypes")
	public static Collection<ExternalApiProviderRegistrar> gatherExternalApiProviders() {
		return ServiceLoader.load(ExternalApiProviderRegistrar.class)
			.stream()
			.map(Provider::get)
			.collect(Collectors.toList());

	}

	@Nonnull
	public static CertificatePath initCertificate(
		final @Nonnull ApiOptions apiOptions,
		final @Nonnull ServerCertificateManager serverCertificateManager
	) {
		final CertificatePath certificatePath = ServerCertificateManager.getCertificatePath(apiOptions.certificate())
			.orElseThrow(() -> new GenericEvitaInternalError("Either certificate path or its private key path is not set"));
		if (apiOptions.certificate().generateAndUseSelfSigned()) {
			final CertificateType[] certificateTypes = apiOptions.endpoints()
				.values()
				.stream()
				.flatMap(
					it -> Stream.of(
						it.isEnabled() && it.getTlsMode() != TlsMode.FORCE_NO_TLS ? CertificateType.SERVER : null,
						it.isEnabled() && it.isMtlsEnabled() ? CertificateType.CLIENT : null
					).filter(Objects::nonNull)
				)
				.distinct()
				.toArray(CertificateType[]::new);
			final List<File> necessaryFiles = Arrays.stream(certificateTypes)
				.flatMap(
					it -> switch (it) {
						case SERVER -> {
							Assert.notNull(
								certificatePath.certificate(),
								"Certificate settings must be set when at least one endpoint requires TLS."
							);
							Assert.notNull(
								certificatePath.privateKey(),
								"Private key settings must be set when at least one endpoint requires TLS."
							);
							yield Stream.of(
								new File(certificatePath.certificate()),
								new File(certificatePath.privateKey())
							);
						}
						case CLIENT -> {
							Assert.notNull(
								apiOptions.certificate().folderPath(),
								"Certificate folder path must be set when at least one endpoint requires mTLS."
							);
							final Path certificateFolder = Path.of(apiOptions.certificate().folderPath());
							yield Stream.of(
								certificateFolder.resolve(CertificateUtils.getGeneratedClientCertificateFileName()).toFile(),
								certificateFolder.resolve(CertificateUtils.getGeneratedClientCertificatePrivateKeyFileName()).toFile()
							);
						}
					}
				)
				.toList();

			// if no end-point requires any certificate skip generation
			if (ArrayUtils.isEmpty(certificateTypes)) {
				log.info("No end-point is configured to use TLS or mTLS. Skipping certificate generation regardless `generateAndUseSelfSigned` is set to true.");
			} else {
				final Path certificateFolderPath = serverCertificateManager.getCertificateFolderPath();
				if (!certificateFolderPath.toFile().exists()) {
					Assert.isTrue(
						certificateFolderPath.toFile().mkdirs(),
						() -> "Cannot create certificate folder path: `" + certificateFolderPath + "`"
					);
				}

				if (necessaryFiles.stream().anyMatch(it -> !it.exists())) {
					try {
						serverCertificateManager.generateSelfSignedCertificate(certificateTypes);
					} catch (Exception e) {
						throw new GenericEvitaInternalError(
							"Failed to generate self-signed certificate: " + e.getMessage(),
							"Failed to generate self-signed certificate",
							e
						);
					}
				} else if (!necessaryFiles.stream().allMatch(File::exists)) {
					throw new EvitaInvalidUsageException("One of the essential certificate files is missing. Please either " +
						"provide all of these files or delete all files in the configured certificate folder and try again."
					);
				}
			}

			printServerCertificateFingerprint(
				serverCertificateManager.getCertificatePath(CertificateUtils.getServerCertName()).toFile()
			);

		} else {
			if ((certificatePath.certificate() == null || !new File(certificatePath.certificate()).exists())
				|| (certificatePath.privateKey() == null || !new File(certificatePath.privateKey()).exists())) {
				throw new GenericEvitaInternalError("Certificate or its private key file does not exist");
			}
		}
		return certificatePath;
	}

	/**
	 * Prints the fingerprint of the server certificate to the console, if the certificate file exists. It is what a
	 * client that downloaded the certificate over plain HTTP verifies the download against.
	 *
	 * @param rootCaFile the server certificate file
	 */
	private static void printServerCertificateFingerprint(@Nonnull File rootCaFile) {
		getServerCertificateFingerPrint(rootCaFile)
			.ifPresent(it -> {
				ConsoleWriter.write(StringUtils.rightPad("Server certificate fingerprint: ", " ", PADDING_START_UP));
				ConsoleWriter.write(it, ConsoleColor.BRIGHT_YELLOW);
				ConsoleWriter.write("\n", ConsoleColor.WHITE);
			});
	}

	/**
	 * Reads server certificate from the file if exists and if so, return its fingerprint.
	 *
	 * @param rootCaFile the server certificate file
	 * @return the fingerprint, or empty when the file does not exist
	 */
	@Nonnull
	private static Optional<String> getServerCertificateFingerPrint(@Nonnull File rootCaFile) {
		if (rootCaFile.exists()) {
			try (InputStream in = new FileInputStream(rootCaFile)) {
				final CertificateFactory certificateFactory = CertificateFactory.getInstance("X.509");
				final String fingerprint = CertificateUtils.getCertificateFingerprint(
					certificateFactory.generateCertificate(in)
				);
				return of(fingerprint);
			} catch (IOException e) {
				throw new GenericEvitaInternalError(
					"Failed to read server certificate: " + e.getMessage(),
					"Failed to read server certificate.",
					e
				);
			} catch (NoSuchAlgorithmException | CertificateException e) {
				throw new GenericEvitaInternalError(
					"Failed to generate certificate fingerprint: " + e.getMessage(),
					"Failed to generate certificate fingerprint.",
					e
				);
			}
		} else {
			return empty();
		}
	}

	/**
	 * Registers API providers based on configuration and returns its references.
	 */
	@Nonnull
	@SuppressWarnings("unchecked")
	private static Map<String, ExternalApiProvider<?>> registerApiProviders(
		@Nonnull Evita evita,
		@Nonnull ExternalApiServer externalApiServer,
		@Nonnull ApiOptions apiOptions,
		@SuppressWarnings("rawtypes") @Nonnull Collection<ExternalApiProviderRegistrar> externalApiProviders
	) {
		//noinspection rawtypes
		return (Map) externalApiProviders
			.stream()
			.sorted(Comparator.comparingInt(ExternalApiProviderRegistrar::getOrder))
			.map(registrar -> {
				final AbstractApiOptions apiProviderConfiguration = apiOptions.endpoints().get(registrar.getExternalApiCode());
				if (apiProviderConfiguration == null || !apiProviderConfiguration.isEnabled()) {
					return null;
				}

				//noinspection unchecked
				return registrar.register(evita, externalApiServer, apiOptions, apiProviderConfiguration);
			})
			.filter(Objects::nonNull)
			.collect(
				Collectors.toMap(
					it -> it.getCode().toLowerCase(Locale.ROOT),
					Function.identity(),
					(externalApiProvider, externalApiProvider2) -> {
						throw new GenericEvitaInternalError(
							"Multiple implementations of `" + externalApiProvider.getCode() + "` found on classpath!"
						);
					},
					LinkedHashMap::new
				)
			);
	}

	/**
	 * Customizes TLS settings for the server. Sets up a mutual TLS verification if requested.
	 */
	private void setupTls(
		@Nonnull ServerBuilder serverBuilder,
		boolean usingSelfSignedGeneratedCertificate,
		@Nonnull CertificatePath certificatePath,
		@Nonnull Scheduler serviceExecutor
	) {
		final boolean shouldStartCertificateChangedWatcher = !usingSelfSignedGeneratedCertificate;
		this.certificateService = new CertificateService(
			this.apiOptions,
			shouldStartCertificateChangedWatcher,
			certificatePath,
			serviceExecutor
		);

		serverBuilder
			.tlsProvider(
			new DynamicTlsProvider(this.certificateService::getTlsKeyPair),
			ServerTlsConfig.builder()
				.clientAuth(ClientAuth.OPTIONAL)
				.tlsCustomizer(customizer -> customizer.trustManager(InsecureTrustManagerFactory.INSTANCE))
				.build());

	}

	/**
	 * Prints information about API endpoint to the server console output.
	 *
	 * @param registeredApiProvider registered API provider
	 */
	private static void logStatusToConsole(
		@Nonnull ExternalApiProvider<?> registeredApiProvider
	) {
		final AbstractApiOptions configuration = registeredApiProvider.getConfiguration();
		ConsoleWriter.write(
			StringUtils.rightPad("API `" + registeredApiProvider.getCode() + "` listening on ", " ", PADDING_START_UP)
		);
		final String[] baseUrls = configuration.getBaseUrls();
		for (int i = 0; i < baseUrls.length; i++) {
			final String url = baseUrls[i];
			if (i > 0) {
				ConsoleWriter.write(", ", ConsoleColor.WHITE);
			}
			ConsoleWriter.write(url, ConsoleColor.DARK_BLUE, ConsoleDecoration.UNDERLINE);
		}
		ConsoleWriter.write("\n", ConsoleColor.WHITE);

		if (registeredApiProvider instanceof ExternalApiProviderWithConsoleOutput<?> consoleOutput) {
			consoleOutput.writeToConsole();
		}
	}

	public ExternalApiServer(
		@Nonnull Evita evita,
		@Nonnull ApiOptions apiOptions
	) {
		this(evita, apiOptions, gatherExternalApiProviders());
	}

	public ExternalApiServer(
		@Nonnull Evita evita,
		@Nonnull ApiOptions apiOptions,
		@SuppressWarnings("rawtypes") @Nonnull Collection<ExternalApiProviderRegistrar> externalApiProviders
	) {
		this.evita = evita;
		this.apiOptions = apiOptions;
		this.taskStatusWatcher = new TaskStatusWatcher(
			evita.management(),
			evita.getServiceExecutor(),
			ProgressingFuture.unrejectableExecutor(evita.getRequestExecutor()),
			TaskStatusWatcher.DEFAULT_POLL_INTERVAL_MILLIS
		);

		final ServerBuilder serverBuilder = Server.builder();
		this.registeredApiProviders = registerApiProviders(
			evita, this, apiOptions, externalApiProviders
		);
		if (this.registeredApiProviders.isEmpty()) {
			log.info("No external API providers were registered. No server will be created.");
			this.server = null;
			return;
		}

		try {
			try {
				final CertificateOptions certificateSettings = apiOptions.certificate();
				final ServerCertificateManager serverCertificateManager =
					new ServerCertificateManager(certificateSettings);
				final CertificatePath certificatePath = certificateSettings.generateAndUseSelfSigned() ?
					initCertificate(apiOptions, serverCertificateManager) :
					(
						certificateSettings.custom() != null &&
							certificateSettings.custom().certificate() != null &&
							!certificateSettings.custom().certificate().isBlank() &&
							certificateSettings.custom().privateKey() != null &&
							!certificateSettings.custom().privateKey().isBlank() ?
							new CertificatePath(
								certificateSettings.custom().certificate(),
								certificateSettings.custom().privateKey(),
								certificateSettings.custom().privateKeyPassword()
							) : null
					);
				// a custom certificate is downloadable over plain HTTP just like a generated one, so it needs the same
				// start-up fingerprint to be verified against (generated mode prints it in `initCertificate`)
				if (!certificateSettings.generateAndUseSelfSigned() && certificatePath != null &&
					apiOptions.atLeastOneEndpointRequiresTls()) {
					printServerCertificateFingerprint(new File(certificatePath.certificate()));
				}
				configureArmeria(evita, serverBuilder, certificatePath, apiOptions);
			} catch (CertificateException | UnrecoverableKeyException | KeyStoreException | IOException |
			         NoSuchAlgorithmException e) {
				throw new GenericEvitaInternalError(
					"Failed to configure Armeria server with provided certificate and private key: " + e.getMessage(),
					"Failed to configure Armeria server with provided certificate and private key.",
					e
				);
			}

			this.server = serverBuilder.build();
			this.registeredApiProviders.values().forEach(ExternalApiProvider::afterAllInitialized);
		} catch (Throwable ex) {
			// A server that fails to construct never goes through the normal shutdown path.
			try {
				this.taskStatusWatcher.close();
				releaseMeterRegistry();
			} catch (RuntimeException releaseFailure) {
				ex.addSuppressed(releaseFailure);
			}
			throw ex;
		}
	}

	/**
	 * Returns the registry backing this server's Prometheus endpoint.
	 *
	 * @return this server's registry with access to the process-wide collectors
	 */
	@Nonnull
	public PrometheusRegistry getPrometheusRegistry() {
		return this.prometheusRegistry;
	}

	/**
	 * Returns {@link ExternalApiProvider} by its {@link ExternalApiProvider#getCode()}.
	 *
	 * The code is matched case-insensitively with root-locale rules, the same way the providers are registered, so
	 * the lookup never depends on the JVM default locale.
	 */
	@Nullable
	public <T extends ExternalApiProvider<?>> T getExternalApiProviderByCode(@Nonnull String code) {
		//noinspection unchecked
		return (T) this.registeredApiProviders.get(code.toLowerCase(Locale.ROOT));
	}

	/**
	 * Returns the API providers registered on this server.
	 *
	 * @return an immutable list of registered providers
	 */
	@Nonnull
	public List<ExternalApiProvider<?>> getRegisteredApiProviders() {
		return List.copyOf(this.registeredApiProviders.values());
	}

	/**
	 * Starts this configured HTTP server with registered APIs.
	 *
	 * Also drives the second phase of the engine boot sequence by invoking
	 * {@link Evita#scheduleInitialCatalogLoading()} after the HTTP ports are open. By this point
	 * every external API provider has been constructed and subscribed to the system CDC stream
	 * (subscriptions happen in each provider's constructor), so host events emitted as catalogs
	 * settle into the live view are guaranteed to reach those subscribers. The call is idempotent:
	 * if the embedding application (e.g. `EvitaServer.run()`) also schedules loading explicitly,
	 * the second invocation is a silent no-op.
	 *
	 * Between opening the ports and scheduling the load, after every provider's `afterStart` has run, each probe
	 * provider is notified through {@link ProbesProvider#onServerStarted(Evita, ExternalApiServer)}.
	 *
	 * **Caveat:** if the `Evita` instance was constructed with the auto-scheduling default
	 * ({@link Evita#Evita(io.evitadb.api.configuration.EvitaConfiguration)}), loading has already
	 * begun before this server's providers attached their subscribers — host events for any
	 * catalog that finished loading in that window were lost. To avoid that race, use
	 * `new Evita(config, false)` when wiring `ExternalApiServer` manually.
	 *
	 * @throws RuntimeException if starting the HTTP server fails or is interrupted
	 */
	public void start() {
		if (this.server == null) {
			// no providers registered → no HTTP ports to open AND no system-CDC subscribers were
			// attached, so the embedded application is responsible for scheduling catalog loading
			return;
		}

		this.server.closeOnJvmShutdown();
		try {
			this.server.start().get();
			this.registeredApiProviders.values().forEach(ExternalApiProvider::afterStart);
			this.getProbeProviders().forEach(probe -> probe.onServerStarted(this.evita, this));
			// every provider has subscribed in its constructor — kick off catalog loading now
			this.evita.scheduleInitialCatalogLoading();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new RuntimeException(e);
		} catch (ExecutionException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Retrieves a list of probe providers from the probes maintainer.
	 *
	 * @return a non-null list of ProbesProvider objects.
	 */
	@Nonnull
	public List<ProbesProvider> getProbeProviders() {
		return this.probesMaintainer.getProbes();
	}

	/**
	 * Stops this running HTTP server and its registered APIs.
	 */
	@Override
	public void close() {
		try {
			closeAsynchronously().get(30, TimeUnit.SECONDS);
		} catch (Exception ex) {
			ConsoleWriter.write("Failed to stop external APIs in dedicated time (30 secs.).\n");
		}
	}

	/**
	 * Stops this running HTTP server and its registered APIs.
	 *
	 * Once Armeria has stopped, its meters are removed from the server's Prometheus scrape registry.
	 *
	 * @return future completed when the server has stopped; repeated calls return the same future
	 */
	@Nonnull
	public CompletableFuture<Void> closeAsynchronously() {
		if (this.stopFuture == null) {
			// open task status subscriptions end before the server stops, so their connections close cleanly
			this.taskStatusWatcher.close();
			if (this.server == null) {
				this.stopFuture = CompletableFuture.completedFuture(null);
			} else {
				this.registeredApiProviders.values().forEach(ExternalApiProvider::beforeStop);
				final long start = System.nanoTime();
				this.stopFuture = this.server.stop()
					.thenAccept(
						unused -> {
							releaseMeterRegistry();
							ConsoleWriter.write(
								"External APIs stopped in " + StringUtils.formatPreciseNano(System.nanoTime() - start) + ".\n");
							this.probesMaintainer.closeProbes();
						}
					);
			}
		}
		return this.stopFuture;
	}

	/**
	 * Closes the Micrometer registry and unregisters its collectors from this server's scrape registry.
	 */
	private void releaseMeterRegistry() {
		if (this.meterRegistry != null) {
			this.meterRegistry.close();
			this.meterRegistry.clear();
		}
	}

	/**
	 * Configures Armeria server with all registered external API providers.
	 *
	 * @param serverBuilder   - Armeria server builder
	 * @param certificatePath - certificate path
	 * @param apiOptions      - API configuration options
	 * @throws CertificateException      when certificate cannot be created
	 * @throws UnrecoverableKeyException when key cannot be recovered
	 * @throws KeyStoreException         when keystore cannot be created or accessed
	 * @throws IOException               when IO operation fails
	 * @throws NoSuchAlgorithmException  when algorithm for creating cipher keys is not found
	 */
	private void configureArmeria(
		@Nonnull Evita evita,
		@Nonnull ServerBuilder serverBuilder,
		@Nullable CertificatePath certificatePath,
		@Nonnull ApiOptions apiOptions
	) throws CertificateException, UnrecoverableKeyException, KeyStoreException, IOException, NoSuchAlgorithmException {
		// in tests we don't wait for shutdowns
		final boolean gracefulShutdown = !"true".equals(System.getProperty(DevelopmentConstants.TEST_RUN));
		// we share worker group both for I/O and service processing, all computations are done in separate executors
		// and having different worker groups for I/O and service processing only slows down the server
		// due to context switching between threads and branch misses
		final EventLoopGroup workerGroup;

		// in tests we don't want to wait for graceful shutdown, so we set it to 0,
		// but in production we want to wait a bit to let all requests finish properly
		if (DevelopmentConstants.isTestRun()) {
			workerGroup = EventLoopGroups
				.builder()
				.numThreads(apiOptions.workerGroupThreadsAsInt())
				.gracefulShutdown(Duration.ofMillis(0), Duration.ofMillis(0))
				.build();
		} else {
			workerGroup = EventLoopGroups
				.builder()
				.numThreads(apiOptions.workerGroupThreadsAsInt())
				.build();
		}

		this.meterRegistry = new PrometheusMeterRegistry(
			PrometheusConfig.DEFAULT, this.prometheusRegistry, Clock.SYSTEM
		);

		// Bind EventLoop metrics to this server's registry.
		MoreMeterBinders
			.eventLoopMetrics(workerGroup, new MeterIdPrefix("armeria.netty.worker"))
			.bindTo(this.meterRegistry);

		// reports RST_STREAM floods and erroneous GOAWAY teardowns that would otherwise leave no trace on the server
		final Http2ConnectionMonitor http2ConnectionMonitor = Http2ConnectionMonitor.fromSystemProperties();

		serverBuilder
			.blockingTaskExecutor(evita.getServiceExecutor(), false)
			// this may be changed in future versions to a limited set
			// but without trusting all client IP addresses the client address source wouldn't be evaluated
			.clientAddressTrustedProxyFilter(inetAddress -> true)
			.clientAddressSources(
				Stream.concat(
					apiOptions
						.headers()
						.forwardedFor()
						.stream()
						.map(ClientAddressSource::ofHeader),
					Stream.of(ClientAddressSource.ofProxyProtocol())
				).toArray(ClientAddressSource[]::new)
			)
			.decorator(DecodingService.newDecorator())
			.decorator(EncodingService.builder()
				.encodableContentTypes(
					MediaType.PLAIN_TEXT,
					MediaType.PLAIN_TEXT_UTF_8,
					MediaType.GRAPHQL,
					MediaType.GRAPHQL_RESPONSE_JSON,
					MediaType.JSON,
					MediaType.JSON_UTF_8
				)
				.newDecorator()
			)
			.decorator(TracingDecorator.newDecorator())
			.errorHandler(LoggingServerErrorHandler.INSTANCE)
			.gracefulShutdownTimeout(gracefulShutdown ? Duration.ofSeconds(1) : Duration.ZERO, gracefulShutdown ? Duration.ofSeconds(1) : Duration.ZERO)
			// keepAliveOnPing = true makes a client's inbound keep-alive ping count as connection activity, so a
			// connection with an actively pinging client is never reaped by the idle timeout - set explicitly
			// rather than riding Armeria's global Flags.defaultServerKeepAliveOnPing (false by default). Without
			// this, the server ignores the driver's own keep-alive ping and reaps the connection regardless.
			.idleTimeoutMillis(apiOptions.idleTimeoutInMillis(), true)
			.requestTimeoutMillis(apiOptions.requestTimeoutInMillis())
			.pingIntervalMillis(apiOptions.pingIntervalMillis())
			// Netty's Rapid-Reset (CVE-2023-44487) defence, which stock Armeria enables at 400 resets per minute -
			// evitaDB turns it OFF by default, because it kills the whole connection (and every unrelated in-flight
			// request on it) for a client that is merely timing out a lot, and evitaDB's clients are usually trusted.
			// The flood is reported by Http2ConnectionMonitor instead of being enforced against
			.http2MaxResetFramesPerWindow(
				http2ConnectionMonitor.getMaxRstFramesPerWindow(),
				http2ConnectionMonitor.getRstFrameWindowSeconds()
			)
			.childChannelPipelineCustomizer(http2ConnectionMonitor::install)
			.serviceWorkerGroup(workerGroup, true)
			.maxRequestLength(apiOptions.maxEntitySizeInBytes())
			.workerGroup(workerGroup, true)
			.meterRegistry(this.meterRegistry)
			.unloggedExceptionsReportInterval(Duration.ofMillis(10));

		if (apiOptions.accessLog()) {
			serverBuilder
				/* remote IP, remote host, remote logname, remote user, timestamp, request line, status code, length,
				   header: Referer, header: User-Agent, total duration in milliseconds */
				.accessLogWriter(
					AccessLogWriter.custom("%a %h %l %u %t %r %s %b %{Referer}i %{User-Agent}i %{totalDurationMillis}L ms"),
					gracefulShutdown
				);
		}

		final List<FixedPathService> fixedPathHandlingServices = new LinkedList<>();
		// objects lazily initialized on first use
		PrefixRoutingService dynamicPathHandlingService = null;

		// list of proxy provider configurations
		final AbstractApiOptions[] proxyConfigs = this.registeredApiProviders.values()
			.stream()
			.filter(ProxyingEndpointProvider.class::isInstance)
			.map(it -> apiOptions.endpoints().get(it.getCode()))
			.filter(AbstractApiOptions::isEnabled)
			.toArray(AbstractApiOptions[]::new);

		// for each API provider do
		for (ExternalApiProvider<?> registeredApiProvider : this.registeredApiProviders.values()) {
			final AbstractApiOptions configuration = apiOptions.endpoints().get(registeredApiProvider.getCode());
			// ok, only for those that are actually enabled ;)
			if (configuration.isEnabled()) {
				for (HostDefinition host : configuration.getHost()) {
					// if the host allows non-TLS interface, set it up
					final TlsMode tlsMode = configuration.getTlsMode();
					if (tlsMode == TlsMode.FORCE_NO_TLS || tlsMode == TlsMode.RELAXED) {
						if (host.localhost()) {
							serverBuilder.port(host.port(), SessionProtocol.HTTP, SessionProtocol.PROXY);
						} else {
							serverBuilder.port(new InetSocketAddress(host.host(), host.port()), SessionProtocol.HTTP, SessionProtocol.PROXY);
						}
					}
					// if the host allows TLS interface, set it up
					if (tlsMode == TlsMode.FORCE_TLS || tlsMode == TlsMode.RELAXED) {
						if (host.localhost()) {
							serverBuilder.port(host.port(), SessionProtocol.HTTPS, SessionProtocol.PROXY);
						} else {
							serverBuilder.port(new InetSocketAddress(host.host(), host.port()), SessionProtocol.HTTPS, SessionProtocol.PROXY);
						}
					}

					// now provide implementation for the host services
					boolean defaultServiceConfigured = false;
					for (HttpServiceDefinition httpServiceDefinition : registeredApiProvider.getHttpServiceDefinitions()) {
						Assert.isPremiseValid(
							httpServiceDefinition != null,
							"HTTP service definition must be set for API provider: " + registeredApiProvider.getCode()
						);
						final String basePath = configuration instanceof ApiWithSpecificPrefix apiWithSpecificPrefix ?
							apiWithSpecificPrefix.getPrefix() : "";

						// calculate base path of the service
						final String servicePath = "/" + basePath +
							ofNullable(httpServiceDefinition)
								.map(HttpServiceDefinition::path)
								.map(it -> !it.isEmpty() && it.charAt(0) == '/' ? it.substring(1) : it)
								.orElse("");

						HttpService service = httpServiceDefinition.service();

						// decorate the service with security decorator
						service = service
							.decorate(
								it -> new HttpServiceSecurityDecorator(
									it,
									apiOptions,
									ArrayUtils.mergeArrays(
										new AbstractApiOptions[]{configuration},
										proxyConfigs
									)
								)
							)
							// and metrics decorator
							.decorate(it -> new HttpMetricDecorator(it, registeredApiProvider.getCode()));

						// decorate the service with connection closing decorator if keepAlive is set to false
						if (!configuration.isKeepAlive()) {
							service = service.decorate(ConnectionClosingDecorator::new);
						}

						if (httpServiceDefinition.pathHandlingMode() == PathHandlingMode.FIXED_PATH_HANDLING) {
							// if the service knows by itself how to route requests (HttpServiceWithRoutes), collect it
							// for later registration
							fixedPathHandlingServices.add(
								new FixedPathService(servicePath, service)
							);
						} else {
							// else use path handling service to route requests to the service's own custom router
							if (dynamicPathHandlingService == null) {
								dynamicPathHandlingService = new PrefixRoutingService();
							}
							dynamicPathHandlingService.addPrefixPath(servicePath, service);

							if (httpServiceDefinition.defaultService()) {
								Assert.isPremiseValid(
									!defaultServiceConfigured,
									"Multiple default services found. Only one service can be default."
								);
								dynamicPathHandlingService.addExactPath(
									"/", (HttpService) (reqCtx, req) -> HttpResponse.ofRedirect(servicePath)
								);
								defaultServiceConfigured = true;
							}
						}
					}
				}
				logStatusToConsole(registeredApiProvider);
			}
		}

		// initialize and customize TLS settings if at least one endpoint requires / allows TLS protocol
		if (apiOptions.atLeastOneEndpointRequiresTls()) {
			Assert.isTrue(
				certificatePath != null,
				"Certificate path must be set when at least one endpoint requires TLS."
			);
			// customize TLS settings
			setupTls(serverBuilder, apiOptions.certificate().generateAndUseSelfSigned(), certificatePath, evita.getServiceExecutor());
			// Bind certificate metrics (expiry, validity) to the shared registry
			MoreMeterBinders
				.certificateMetrics(new File(certificatePath.certificate()), new MeterIdPrefix("armeria.server.certificate"))
				.bindTo(this.meterRegistry);
		}

		// we need to process APIs with PathHandlingMode.FIXED_PATH_HANDLING first,
		// because the DYNAMIC_PATH_HANDLING catches all other requests on the same route
		for (FixedPathService fixedPathHandlingService : fixedPathHandlingServices) {
			serverBuilder.serviceUnder(fixedPathHandlingService.servicePath(), fixedPathHandlingService.service());
		}

		// if path handling service is set, use it for all requests
		if (dynamicPathHandlingService != null) {
			serverBuilder.service("glob:/**", new WebSocketEnablingService(dynamicPathHandlingService, dynamicPathHandlingService))
				.decorator(LoggingService.newDecorator());
		}
	}

	/**
	 * Reloads certificates if any of them was modified.
	 *
	 * @return true if any certificate was modified and reloaded, false otherwise
	 */
	public boolean reloadCertificatesIfAnyModified() {
		if (this.certificateService != null) {
			return this.certificateService.reloadCertificatesIfAnyModified();
		} else {
			return false;
		}
	}

	/**
	 * Returns loaded certificates.
	 * @return loaded certificates
	 */
	@Nullable
	public LoadedCertificates getLoadedCertificates() {
		return this.certificateService == null ?
			null : this.certificateService.getLoadedCertificates();
	}

	/**
	 * Fixed path services must be initialized prior to dynamic path handling service.
	 *
	 * @param servicePath fixed path of the service
	 * @param service     service to be handled
	 */
	private record FixedPathService(
		@Nonnull String servicePath,
		@Nonnull HttpService service
	) {
	}

}
