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

import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.snapshots.InfoSnapshot;
import io.prometheus.metrics.model.snapshots.InfoSnapshot.InfoDataPointSnapshot;
import io.prometheus.metrics.model.snapshots.MetricSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static io.evitadb.test.TestTags.OBSERVABILITY;
import static io.evitadb.test.TestTags.OBSERVABILITY_API;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the `io_evitadb_query_exported_label_info` metric that lists the query labels exported as Prometheus
 * dimensions, so that dashboards can discover them without knowing the server configuration.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("MetricHandler exported query label metric")
@Tag(OBSERVABILITY_API)
@Tag(OBSERVABILITY)
class MetricHandlerExportedQueryLabelsTest {

	@AfterEach
	void tearDown() {
		MetricHandler.publishExportedQueryLabels(Set.of());
	}

	@Test
	@DisplayName("publishes every exported label with the dimension the query metrics use")
	void shouldPublishEveryExportedLabelWithItsDimension() {
		MetricHandler.publishExportedQueryLabels(Set.of("job_name", "rest-method"));

		assertEquals(
			Map.of("job_name", "job_name", "rest-method", "rest_method"),
			readPublishedLabels()
		);
	}

	@Test
	@DisplayName("replaces the labels published by a previous initialization")
	void shouldReplacePreviouslyPublishedLabels() {
		MetricHandler.publishExportedQueryLabels(Set.of("job_name", "rest_method"));
		MetricHandler.publishExportedQueryLabels(Set.of("tenant"));

		assertEquals(Map.of("tenant", "tenant"), readPublishedLabels());
	}

	@Test
	@DisplayName("publishes no data point when no label is exported")
	void shouldPublishNothingWhenNoLabelIsExported() {
		MetricHandler.publishExportedQueryLabels(Set.of("job_name"));
		MetricHandler.publishExportedQueryLabels(Set.of());

		assertEquals(Map.of(), readPublishedLabels());
	}

	/**
	 * Scrapes the default registry and returns the published labels as a map from the configured query label name
	 * to its Prometheus dimension.
	 *
	 * @return the published labels, empty when the metric has no data point
	 */
	private static Map<String, String> readPublishedLabels() {
		final Map<String, String> result = new TreeMap<>();
		for (final MetricSnapshot snapshot : PrometheusRegistry.defaultRegistry.scrape()) {
			if (snapshot instanceof final InfoSnapshot infoSnapshot
				&& "io_evitadb_query_exported_label".equals(infoSnapshot.getMetadata().getName())) {
				for (final InfoDataPointSnapshot dataPoint : infoSnapshot.getDataPoints()) {
					result.put(dataPoint.getLabels().get("query_label"), dataPoint.getLabels().get("dimension"));
				}
			}
		}
		return result;
	}

}
