/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

import com.linecorp.armeria.common.HttpData;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.http.CancellationSupport;
import io.prometheus.metrics.exporter.common.PrometheusScrapeHandler;
import io.prometheus.metrics.model.registry.PrometheusRegistry;

import javax.annotation.Nonnull;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * This service provides Prometheus metrics in text format. The service mimics original PrometheusServlet behavior.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class PrometheusMetricsHttpService implements HttpService {
	private final Evita evita;
	private final PrometheusScrapeHandler prometheusScrapeHandler;

	public PrometheusMetricsHttpService(@Nonnull Evita evita) {
		this(evita, PrometheusRegistry.defaultRegistry);
	}

	/**
	 * Creates a service that exposes metrics from the supplied registry.
	 *
	 * @param evita the engine providing the request executor
	 * @param prometheusRegistry the registry backing the scrape endpoint
	 */
	public PrometheusMetricsHttpService(@Nonnull Evita evita, @Nonnull PrometheusRegistry prometheusRegistry) {
		this.evita = evita;
		this.prometheusScrapeHandler = new PrometheusScrapeHandler(prometheusRegistry);
	}

	@Nonnull
	@Override
	public HttpResponse serve(@Nonnull ServiceRequestContext ctx, @Nonnull HttpRequest req) {
		final CompletableFuture<HttpResponse> result = CancellationSupport.submitWithCancellation(
			ctx,
			this.evita.getRequestExecutor(),
			() -> {
				try (final ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
					final ArmeriaPrometheusHttpExchangeAdapter exchange =
						new ArmeriaPrometheusHttpExchangeAdapter(ctx, req, outputStream);
					this.prometheusScrapeHandler.handleRequest(exchange);
					return HttpResponse.of(exchange.headersBuilder().build(), HttpData.copyOf(outputStream.toByteArray()));
				} catch (IOException e) {
					return HttpResponse.ofFailure(e);
				}
			}
		);
		return HttpResponse.of(result);
	}

}
