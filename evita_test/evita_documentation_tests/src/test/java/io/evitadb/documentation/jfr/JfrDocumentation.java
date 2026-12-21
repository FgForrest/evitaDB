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

package io.evitadb.documentation.jfr;

import io.evitadb.api.configuration.metric.MetricType;
import io.evitadb.api.observability.annotation.ExportDurationMetric;
import io.evitadb.api.observability.annotation.ExportInvocationMetric;
import io.evitadb.api.observability.annotation.ExportMetric;
import io.evitadb.api.observability.annotation.ExportMetricLabel;
import io.evitadb.core.metric.event.CustomMetricsExecutionEvent;
import io.evitadb.dataType.data.ReflectionCachingBehaviour;
import io.evitadb.externalApi.observability.metric.EvitaJfrEventRegistry;
import io.evitadb.externalApi.observability.metric.MetricHandler;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ReflectionLookup;
import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Label;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * This class generates referential documentation for Java Flight Recorder (JFR) events and metrics generated from them.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@Tag(ENGINE)
@Tag(OBSERVABILITY)
public class JfrDocumentation implements EvitaTestSupport {
	/**
	 * Path suffix shared by every module's production source root, e.g. `evita_engine/src/main/java`.
	 */
	private static final Path MAIN_SOURCE_ROOT_SUFFIX = Path.of("src", "main", "java");
	/**
	 * Directory names never searched for source roots - build output, VCS metadata and front-end dependencies.
	 */
	private static final Set<String> SKIPPED_DIRECTORIES = Set.of("target", ".git", "node_modules");
	private static final String JFR_REFERENCE_DOCUMENTATION = "documentation/user/en/operate/reference/jfr-events.md";
	private static final String METRICS_DOCUMENTATION = "documentation/user/en/operate/reference/metrics.md";

	@Test
	void updateJfrReferenceDocumentation() throws IOException {
		generateJfrReferenceDocumentation();
		generateMetricsDocumentation();
	}

	/**
	 * Generates reference documentation for all custom JFR events.
	 *
	 * @throws IOException if an I/O error occurs
	 */
	@Disabled
	private void generateJfrReferenceDocumentation() throws IOException {
		final ReflectionLookup lookup = ReflectionLookup.NO_CACHE_INSTANCE;
		final Path rootDirectory = getRootDirectory();
		final List<Path> sourceRoots = findMainSourceRoots(rootDirectory);
		final Path jfrReferencePath = rootDirectory.resolve(JFR_REFERENCE_DOCUMENTATION);
		try (Writer writer = new FileWriter(jfrReferencePath.toFile(), StandardCharsets.UTF_8, false)) {
			// write header
			writer.write("### Java Flight Recorder (JFR) Events\n\n");

			// group events by category
			final Map<String, List<Class<? extends CustomMetricsExecutionEvent>>> groupedEvents = EvitaJfrEventRegistry.getEventClasses()
				.stream()
				.collect(
					Collectors.groupingBy(
						it -> {
							final Category classAnnotation = lookup.getClassAnnotation(it, Category.class);
							Assert.isPremiseValid(classAnnotation != null, "Event class " + it.getName() + " is missing @Category annotation");
							final String[] groups = classAnnotation.value();
							return Arrays.stream(groups).skip(1).collect(Collectors.joining(" / "));
						}
					)
				);

			// write documentation for each category
			groupedEvents.entrySet()
				.stream()
				// sort categories by name
				.sorted(Entry.comparingByKey())
				.forEach(
					group -> {
						try {
							writer.write("#### " + group.getKey() + "\n\n");
							writer.write("<dl>\n");
							group.getValue()
								.stream()
								// sort events by class name
								.sorted(Comparator.comparing(Class::getSimpleName))
								.forEach(
									event -> {
										try {
											writer.write("  <dt><SourceClass>" + resolveSourcePath(rootDirectory, sourceRoots, event) + "</SourceClass> " + lookup.getClassAnnotation(event, Label.class).value() + "</dt>\n");
											writer.write("  <dd>" + lookup.getClassAnnotation(event, Description.class).value() + "</dd>\n");
										} catch (IOException e) {
											throw new RuntimeException(e);
										}
									});
							writer.write("</dl>\n\n");
						} catch (IOException e) {
							throw new RuntimeException(e);
						}
					}
				);
		}
	}

	/**
	 * Lists the production source roots (`<module>/src/main/java`) of every module in the repository. Events are
	 * declared across several modules - the engine, the external APIs, the traffic recorder - so the module of a class
	 * cannot be assumed and has to be looked up.
	 *
	 * @param rootDirectory root directory of the repository
	 * @return source roots found anywhere below the root, build output and VCS metadata excluded
	 * @throws IOException if the directory tree cannot be traversed
	 */
	@Nonnull
	private static List<Path> findMainSourceRoots(@Nonnull Path rootDirectory) throws IOException {
		final List<Path> sourceRoots = new ArrayList<>(64);
		Files.walkFileTree(
			rootDirectory,
			new SimpleFileVisitor<>() {
				@Nonnull
				@Override
				public FileVisitResult preVisitDirectory(@Nonnull Path dir, @Nonnull BasicFileAttributes attrs) {
					final Path fileName = dir.getFileName();
					if (fileName != null && SKIPPED_DIRECTORIES.contains(fileName.toString())) {
						return FileVisitResult.SKIP_SUBTREE;
					} else if (dir.endsWith(MAIN_SOURCE_ROOT_SUFFIX)) {
						sourceRoots.add(dir);
						return FileVisitResult.SKIP_SUBTREE;
					} else {
						return FileVisitResult.CONTINUE;
					}
				}
			}
		);
		return sourceRoots;
	}

	/**
	 * Resolves the repository-relative path of the source file declaring the given event class, in the form the
	 * `SourceClass` documentation component links to.
	 *
	 * @param rootDirectory root directory of the repository
	 * @param sourceRoots   production source roots found by {@link #findMainSourceRoots(Path)}
	 * @param eventClass    the event class to locate
	 * @return the path of the source file relative to the repository root, with forward slashes
	 * @throws io.evitadb.exception.GenericEvitaInternalError when no source root, or more than one, declares the class
	 */
	@Nonnull
	private static String resolveSourcePath(
		@Nonnull Path rootDirectory,
		@Nonnull List<Path> sourceRoots,
		@Nonnull Class<?> eventClass
	) {
		final String relativeSourceFile = eventClass.getName().replace('.', '/') + ".java";
		final List<Path> candidates = sourceRoots.stream()
			.map(sourceRoot -> sourceRoot.resolve(relativeSourceFile))
			.filter(Files::isRegularFile)
			.toList();
		Assert.isPremiseValid(
			candidates.size() == 1,
			() -> "Expected exactly one source file for event class `" + eventClass.getName() + "`, but found " +
				candidates.size() + ": " + candidates
		);
		return rootDirectory.relativize(candidates.get(0)).toString().replace('\\', '/');
	}

	/**
	 * Generates reference documentation for all custom metrics.
	 * @throws IOException if an I/O error occurs
	 */
	private void generateMetricsDocumentation() throws IOException {
		final ReflectionLookup lookup = new ReflectionLookup(ReflectionCachingBehaviour.CACHE);
		final Path jfrReferencePath = getRootDirectory().resolve(METRICS_DOCUMENTATION);
		try (Writer writer = new FileWriter(jfrReferencePath.toFile(), StandardCharsets.UTF_8, false)) {
			// write header
			writer.write("### Metrics\n\n");

			// collect all labels used in metrics — JFR-driven labels harvested from event
			// classes plus the labels of statically registered metrics in MetricHandler
			final List<MetricLabel> labels = Stream.concat(
				EvitaJfrEventRegistry.getEventClasses()
					.stream()
					.flatMap(it -> {
						final Map<Field, List<ExportMetricLabel>> fields = lookup.getFields(it, ExportMetricLabel.class);
						return fields.entrySet()
							.stream()
							.map(
								field -> {
									final ExportMetricLabel annotation = field.getValue().get(0);
									final String label = ofNullable(field.getKey().getAnnotation(Label.class)).map(Label::value).orElse("N/A");
									final String description = ofNullable(field.getKey().getAnnotation(Description.class)).map(Description::value).orElse("N/A");
									return new MetricLabel(
										ofNullable(annotation.value()).filter(value -> !value.isBlank()).orElse(field.getKey().getName()),
										"<strong>" + label + "</strong>: " + description
									);
								});
					}),
				STATIC_METRIC_LABELS.stream()
			)
				// we care only about distinct labels
				.distinct()
				// sort labels by name
				.sorted(Comparator.comparing(MetricLabel::name))
				.toList();

			// write used terms section for each of it
			writer.write("<UsedTerms>\n");
			writer.write("  <h4>Labels used in metrics</h4>\n");
			writer.write("  <dl>\n");
			for (MetricLabel label : labels) {
				writer.write("    <dt>" + label.name() + "</dt>\n");
				writer.write("    <dd>" + label.description() + "</dd>\n");
			}
			writer.write("  </dl>\n");
			writer.write("</UsedTerms>\n\n");

			// group metrics by category
			final Map<String, List<Class<? extends CustomMetricsExecutionEvent>>> groupedEvents = EvitaJfrEventRegistry.getEventClasses()
				.stream()
				.collect(
					Collectors.groupingBy(
						it -> {
							final Category classAnnotation = lookup.getClassAnnotation(it, Category.class);
							Assert.isPremiseValid(classAnnotation != null, "Event class " + it.getName() + " is missing @Category annotation");
							final String[] groups = classAnnotation.value();
							return Arrays.stream(groups).skip(1).collect(Collectors.joining(" / "));
						}
					)
				);

			// write documentation for each category
			groupedEvents.entrySet()
				.stream()
				// sort categories by name
				.sorted(Entry.comparingByKey())
				.forEach(
					group -> {
						try {
							writer.write("#### " + group.getKey() + "\n\n");
							writer.write("<dl>\n");
							group.getValue()
								.stream()
								.flatMap(
									it -> Stream.of(
										// union invocation metric
										ofNullable(lookup.getClassAnnotation(it, ExportInvocationMetric.class)).stream().map(ann -> toInvocationMetric(it, ann, lookup)),
										// duration metric
										ofNullable(lookup.getClassAnnotation(it, ExportDurationMetric.class)).stream().map(ann -> toDurationMetric(it, ann, lookup)),
										// and custom metrics in the class
										lookup.getFields(it, ExportMetric.class).entrySet().stream().map(
											field -> {
												final ExportMetric annotation = field.getValue().get(0);
												final String label = ofNullable(field.getKey().getAnnotation(Label.class)).map(Label::value).orElse("N/A");
												final String description = ofNullable(field.getKey().getAnnotation(Description.class)).map(Description::value).orElse("N/A");
												return new Metric(
													MetricHandler.composeMetricName(it, annotation, of(annotation.metricName()).filter(metricName -> !metricName.isBlank()).orElse(field.getKey().getName())),
													annotation.metricType().name(),
													"<strong>" + label + "</strong>: " + description,
													getLabels(it, lookup)
												);
											}
										)
									).flatMap(Function.identity())
								)
								// sort them by name
								.sorted(Comparator.comparing(Metric::name))
								// and print them
								.forEach(
									metric -> {
										try {
											writer.write("  <dt><code>" + metric.name() + "</code> (" + metric.metricType() +  ")</dt>\n");
											writer.write("  <dd>");
											writer.write(metric.description());
											// if there are labels referred by the metrics list them including link to used terms
											if (metric.labels().length > 0) {
												writer.write("<br/><br/><strong>Labels:</strong> ");
												writer.write(Arrays.stream(metric.labels())
													.map(label -> "<Term>" + label + "</Term>").collect(Collectors.joining(", ")));
												writer.write("<br/>");
											}
											writer.write("</dd>\n");

										} catch (IOException e) {
											throw new RuntimeException(e);
										}
									});
							writer.write("</dl>\n\n");
						} catch (IOException e) {
							throw new RuntimeException(e);
						}
					}
				);

			// statically registered metrics — these are not driven by JFR events but by direct
			// Prometheus-core registration in MetricHandler (build info, error counters, probes).
			writeStaticMetricsSection(writer);
		}
	}

	/**
	 * Writes a "Static metrics" section listing metrics that {@link MetricHandler} registers
	 * directly with the Prometheus registry — i.e. metrics whose values do not flow through
	 * the JFR pipeline. This includes the build-info metric as well as the long-standing
	 * error counters and health/readiness probes.
	 *
	 * @param writer destination writer for `metrics.md`
	 * @throws IOException if writing fails
	 */
	private static void writeStaticMetricsSection(@Nonnull Writer writer) throws IOException {
		writer.write("#### Static metrics\n\n");
		writer.write("<dl>\n");
		for (Metric metric : STATIC_METRICS) {
			writer.write("  <dt><code>" + metric.name() + "</code> (" + metric.metricType() + ")</dt>\n");
			writer.write("  <dd>");
			writer.write(metric.description());
			if (metric.labels().length > 0) {
				writer.write("<br/><br/><strong>Labels:</strong> ");
				writer.write(Arrays.stream(metric.labels())
					.map(label -> "<Term>" + label + "</Term>").collect(Collectors.joining(", ")));
				writer.write("<br/>");
			}
			writer.write("</dd>\n");
		}
		writer.write("</dl>\n\n");
	}

	/**
	 * Glossary entries for the labels referenced by {@link #STATIC_METRICS}. They are
	 * merged into the page-wide <code>UsedTerms</code> block so the static-metrics section
	 * uses the same <code>&lt;Term&gt;</code> rendering as the JFR-driven sections.
	 */
	private static final List<MetricLabel> STATIC_METRIC_LABELS = List.of(
		new MetricLabel("version", "<strong>evitaDB version</strong>: The Maven version of the running evitaDB build."),
		new MetricLabel("commit", "<strong>Commit hash</strong>: Abbreviated Git commit hash injected into the manifest at build time."),
		new MetricLabel("java_version", "<strong>JVM version</strong>: The <code>java.version</code> system property of the JVM running evitaDB."),
		new MetricLabel("problem_type", "<strong>Health problem type</strong>: Identifier of the active health problem."),
		new MetricLabel("api_type", "<strong>API type</strong>: External API whose readiness is being reported (REST, GraphQL, gRPC, ...)."),
		new MetricLabel("error_type", "<strong>Error type</strong>: Class of the error being counted."),
		new MetricLabel(
			"query_label",
			"<strong>Query label</strong>: Name of a query label listed in <code>exportedQueryLabels</code>, " +
				"as configured."
		),
		new MetricLabel(
			"dimension",
			"<strong>Prometheus dimension</strong>: Name of the dimension under which an exported query label " +
				"appears on the query metrics (the sanitized configured name)."
		)
	);

	/**
	 * Hard-coded descriptors for the metrics statically registered in {@link MetricHandler}.
	 * The list is small and changes rarely; keeping it here avoids reflective discovery and
	 * the runtime coupling that would come with it. The companion
	 * `JfrDocumentationStaticMetricsParityTest` scrapes the Prometheus default registry
	 * after `MetricHandler` class-loads and asserts parity, so a forgotten update breaks
	 * the build rather than producing stale docs.
	 */
	static final List<Metric> STATIC_METRICS = List.of(
		new Metric(
			"io_evitadb_build_info",
			"INFO",
			"<strong>evitaDB build information</strong>: a constant <code>info</code> metric exposing the running server's version, abbreviated git commit hash and JVM version. Useful for tracking deployments without consulting logs.",
			new String[]{"version", "commit", "java_version"}
		),
		new Metric(
			"io_evitadb_query_exported_label_info",
			"INFO",
			"<strong>Exported query labels</strong>: a constant <code>info</code> metric with one data point per " +
				"query label listed in <code>exportedQueryLabels</code>, carrying its configured name and the " +
				"Prometheus dimension it is exported under. Dashboards use it to discover the exported dimensions " +
				"without knowing the server configuration; it has no data points when no query label is exported.",
			new String[]{"query_label", "dimension"}
		),
		new Metric(
			"io_evitadb_probe_health_problem",
			"GAUGE",
			"<strong>Health problem indicator</strong>: set to <code>1</code> while the named health problem is active and reset to <code>0</code> once it clears.",
			new String[]{"problem_type"}
		),
		new Metric(
			"io_evitadb_probe_api_readiness",
			"GAUGE",
			"<strong>API readiness</strong>: <code>1</code> when the named external API is ready to serve traffic (verified via internal HTTP probe), <code>0</code> otherwise.",
			new String[]{"api_type"}
		),
		new Metric(
			"jvm_errors_total",
			"COUNTER",
			"<strong>JVM errors</strong>: total number of internal JVM errors, partitioned by error type.",
			new String[]{"error_type"}
		),
		new Metric(
			"io_evitadb_errors_total",
			"COUNTER",
			"<strong>evitaDB errors</strong>: total number of internal evitaDB errors, partitioned by error type.",
			new String[]{"error_type"}
		),
		new Metric(
			"io_evitadb_client_errors_total",
			"COUNTER",
			"<strong>Client errors</strong>: total number of <code>EvitaInvalidUsageException</code>s raised by client requests, partitioned by error type.",
			new String[]{"error_type"}
		)
	);

	/**
	 * Transform {@link ExportInvocationMetric} to metric record.
	 *
	 * @param eventClass the event class
	 * @param invocationMetric annotation
	 * @param lookup reflection accessor
	 * @return translated metric
	 */
	@Nonnull
	private static Metric toInvocationMetric(
		@Nonnull Class<? extends CustomMetricsExecutionEvent> eventClass,
		@Nonnull ExportInvocationMetric invocationMetric,
		@Nonnull ReflectionLookup lookup
	) {
		return new Metric(
			MetricHandler.composeMetricName(eventClass, invocationMetric.value()),
			MetricType.COUNTER.name(),
			invocationMetric.label(),
			getLabels(eventClass, lookup)
		);
	}

	/**
	 * Transform {@link ExportDurationMetric} to metric record.
	 *
	 * @param eventClass the event class
	 * @param durationMetric annotation
	 * @param lookup reflection accessor
	 * @return translated metric
	 */
	@Nonnull
	private static Metric toDurationMetric(
		@Nonnull Class<? extends CustomMetricsExecutionEvent> eventClass,
		@Nonnull ExportDurationMetric durationMetric,
		@Nonnull ReflectionLookup lookup
	) {
		return new Metric(
			MetricHandler.composeMetricName(eventClass, durationMetric.value()),
			MetricType.HISTOGRAM.name(),
			durationMetric.label(),
			getLabels(eventClass, lookup)
		);
	}

	/**
	 * Extracts label names in {@link ExportMetricLabel} from the event class.
	 *
	 * @param eventClass the event class
	 * @param lookup reflection accessor
	 * @return array of label names
	 */
	@Nonnull
	private static String[] getLabels(
		@Nonnull Class<?> eventClass,
		@Nonnull ReflectionLookup lookup
	) {
		return lookup.getFields(eventClass, ExportMetricLabel.class)
			.entrySet()
			.stream()
			.map(it -> it.getValue().stream().map(ExportMetricLabel::value).filter(value -> !value.isBlank()).findFirst().orElse(it.getKey().getName()))
			.distinct()
			.sorted()
			.toArray(String[]::new);
	}

	/**
	 * Metrics record used for printing the documentation.
	 *
	 * @param name name of the metric
	 * @param metricType metric type (counter, gauge etc.)
	 * @param description description
	 * @param labels array of label names used in metrics
	 */
	record Metric(
		@Nonnull String name,
		@Nonnull String metricType,
		@Nonnull String description,
		@Nonnull String[] labels
	) {}

	/**
	 * Metric label record.
	 *
	 * @param name name of the label
	 * @param description description of the label
	 */
	private record MetricLabel(
		@Nonnull String name,
		@Nonnull String description
	) {}

}
