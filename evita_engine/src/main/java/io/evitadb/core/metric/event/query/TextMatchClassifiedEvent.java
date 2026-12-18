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

package io.evitadb.core.metric.event.query;

import io.evitadb.api.observability.annotation.ExportInvocationMetric;
import io.evitadb.api.observability.annotation.ExportMetricLabel;
import jdk.jfr.Description;
import jdk.jfr.Enabled;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Records the text-match class of a finished logical query. The type is disabled by default and is enabled only
 * while a JFR recording or the metric exporter subscribes to it, so {@link #isRecordingEnabled()} lets query
 * planning skip all occurrence work when nobody listens. At most one event is committed per logical query, never
 * from a dry run, and before the query's {@link FinishedEvent} is finished and committed.
 */
@Name(AbstractQueryEvent.PACKAGE_NAME + ".TextMatchClassified")
@Label("Query text match classified")
@Description("Text-match classification of a finished query.")
@Enabled(false)
@ExportInvocationMetric(label = "Queries classified by text match")
public class TextMatchClassifiedEvent extends AbstractQueryEvent {
	/** JFR metadata whose enabled state follows subscriptions to this event; null without Flight Recorder support. */
	@Nullable private static final EventType EVENT_TYPE = lookUpEventType();

	/**
	 * Reads the JFR metadata of this event once, at class initialization.
	 *
	 * The JDK throws `InternalError` from `EventType.getEventType` exactly when its internal `JVMSupport` reports the
	 * JVM as having no Flight Recorder support. That state is fixed at JVM start, so such a JVM can never record this
	 * event and caching null is correct. Letting the error escape would instead fail class initialization and with it
	 * every query planned while the text-match switch is on. `FlightRecorder.isAvailable()` cannot replace the catch:
	 * a JVM started with `-XX:-FlightRecorder` reports false until a recording starts the recorder on demand, and the
	 * JDK documents that value as unsafe to cache.
	 *
	 * @return the event type, or null on a JVM without Flight Recorder support
	 */
	@Nullable
	private static EventType lookUpEventType() {
		try {
			return EventType.getEventType(TextMatchClassifiedEvent.class);
		} catch (InternalError ex) {
			return null;
		}
	}

	/**
	 * Checks the current subscription without creating a query event.
	 * @return true when a recording enables this event type; always false on a JVM without Flight Recorder support
	 */
	public static boolean isRecordingEnabled() {
		return EVENT_TYPE != null && EVENT_TYPE.isEnabled();
	}

	/** Collection queried, or null for a query without a collection. */
	@Label("Entity type")
	@Description("The name of the related entity type (collection).")
	@ExportMetricLabel
	@Nullable
	private final String entityType;

	/** Classification of the final result's text matches; null until {@link #classify(String)} assigns it. */
	@Label("Text match")
	@Description("Classifies the result as none, noMatch, matched, or unknown.")
	@ExportMetricLabel
	@Nullable
	private String textMatch;

	/**
	 * Creates a classification event for the query.
	 * @param catalogName the catalog executing the query
	 * @param entityType the queried collection, or null for a query without a collection
	 */
	public TextMatchClassifiedEvent(@Nonnull String catalogName, @Nullable String entityType) {
		super(catalogName);
		this.entityType = entityType;
	}

	/**
	 * Assigns the class after a successful evaluation.
	 * @param textMatch classification of the query result
	 */
	public void classify(@Nonnull String textMatch) {
		this.textMatch = textMatch;
	}
}
