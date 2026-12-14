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

package io.evitadb.api.requestResponse.trafficRecording;

import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * This container holds information about single entity enrichment.
 *
 * @param sessionSequenceOrder   the session sequence order of the enrichment (similar to session id but monotonic)
 * @param sessionId              the session id which the enrichment belongs to
 * @param recordSessionOffset    the order (sequence) of the record in the session
 * @param sessionRecordsCount    the total count of the records in the session
 * @param query                  the query accompanying the enrichment
 * @param created                the time when the enrichment was executed
 * @param durationInMilliseconds the duration of the enrichment execution within the session in milliseconds
 * @param ioFetchCount           the number of IO fetches performed by the enrichment
 * @param ioFetchedSizeBytes     the total size of the data fetched by the enrichment in bytes
 * @param primaryKey             the primary key of the record being enriched
 * @param finishedWithError      the error message if the enrichment finished with an error
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public record EntityEnrichmentContainer(
	@Nullable Long sessionSequenceOrder,
	@Nonnull UUID sessionId,
	int recordSessionOffset,
	@Nullable Integer sessionRecordsCount,
	@Nonnull Query query,
	@Nonnull OffsetDateTime created,
	int durationInMilliseconds,
	int ioFetchCount,
	int ioFetchedSizeBytes,
	int primaryKey,
	@Nullable String finishedWithError
) implements TrafficRecording, Serializable {
	@Serial private static final long serialVersionUID = 3953207106625999201L;

	public EntityEnrichmentContainer(
		@Nonnull UUID sessionId,
		int recordSessionOffset,
		@Nonnull Query query,
		@Nonnull OffsetDateTime created,
		int durationInMilliseconds,
		int ioFetchCount,
		int ioFetchedSizeBytes,
		int primaryKey,
		@Nullable String finishedWithError
	) {
		this(
			null,
			sessionId,
			recordSessionOffset,
			null,
			query,
			created,
			durationInMilliseconds,
			ioFetchCount,
			ioFetchedSizeBytes,
			primaryKey,
			finishedWithError
		);
	}

	@Nonnull
	@Override
	public TrafficRecordingType type() {
		return TrafficRecordingType.ENRICHMENT;
	}

}
