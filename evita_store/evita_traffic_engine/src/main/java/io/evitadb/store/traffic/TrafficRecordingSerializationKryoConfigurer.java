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

package io.evitadb.store.traffic;

import com.esotericsoftware.kryo.Kryo;
import io.evitadb.api.requestResponse.trafficRecording.EntityEnrichmentContainer;
import io.evitadb.api.requestResponse.trafficRecording.EntityFetchContainer;
import io.evitadb.api.requestResponse.trafficRecording.MutationContainer;
import io.evitadb.api.requestResponse.trafficRecording.QueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionCloseContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionStartContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryStatisticsContainer;
import io.evitadb.spi.store.catalog.trafficRecorder.TrafficRecorder;
import io.evitadb.store.entity.serializer.SerialVersionBasedSerializer;
import io.evitadb.store.traffic.serializer.MutationContainerSerializer;
import io.evitadb.store.traffic.serializer.QueryContainerSerializer;
import io.evitadb.store.traffic.serializer.RecordEnrichmentContainerSerializer;
import io.evitadb.store.traffic.serializer.RecordFetchContainerSerializer;
import io.evitadb.store.traffic.serializer.SessionCloseContainerSerializer;
import io.evitadb.store.traffic.serializer.SessionStartContainerSerializer;
import io.evitadb.store.traffic.serializer.SourceQueryContainerSerializer;
import io.evitadb.store.traffic.serializer.SourceQueryStatisticsContainerSerializer;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.function.Consumer;

/**
 * This {@link Consumer} implementation takes default Kryo instance and registers additional serializers that are
 * required to (de)serialize {@link TrafficRecorder} containers.
 *
 * Registration IDs are positional. Append new registrations at the tail.
 * Keep each registration in the literal {@code new SerialVersionBasedSerializer<>(new XSerializer(), X.class)} form,
 * without helper methods or loops, because the `kryo-bwc-audit` backward-compatibility audit parses it.
 * For a payload change, bump the class's `serialVersionUID` and register the previous serializer as a read-only
 * snapshot named `XSerializer_YYYY_M` using `.addBackwardCompatibleSerializer(<oldUid>L, ...)`.
 * The snapshot's `write` method must throw.
 */
public class TrafficRecordingSerializationKryoConfigurer implements Consumer<Kryo> {
	private static final int TRAFFIC_RECORDING_BASE = 5000;
	public static final TrafficRecordingSerializationKryoConfigurer INSTANCE = new TrafficRecordingSerializationKryoConfigurer();

	@Override
	public void accept(@Nonnull Kryo kryo) {
		int index = TRAFFIC_RECORDING_BASE;

		kryo.register(
			SessionStartContainer.class,
			new SerialVersionBasedSerializer<>(new SessionStartContainerSerializer(), SessionStartContainer.class),
			index++
		);
		kryo.register(
			SessionCloseContainer.class,
			new SerialVersionBasedSerializer<>(new SessionCloseContainerSerializer(), SessionCloseContainer.class),
			index++
		);
		kryo.register(
			QueryContainer.class,
			new SerialVersionBasedSerializer<>(new QueryContainerSerializer(), QueryContainer.class),
			index++
		);
		kryo.register(
			MutationContainer.class,
			new SerialVersionBasedSerializer<>(new MutationContainerSerializer(), MutationContainer.class),
			index++
		);
		kryo.register(
			EntityFetchContainer.class,
			new SerialVersionBasedSerializer<>(new RecordFetchContainerSerializer(), EntityFetchContainer.class),
			index++
		);
		kryo.register(
			EntityEnrichmentContainer.class,
			new SerialVersionBasedSerializer<>(
				new RecordEnrichmentContainerSerializer(), EntityEnrichmentContainer.class
			),
			index++
		);
		kryo.register(
			SourceQueryContainer.class,
			new SerialVersionBasedSerializer<>(new SourceQueryContainerSerializer(), SourceQueryContainer.class),
			index++
		);
		kryo.register(
			SourceQueryStatisticsContainer.class,
			new SerialVersionBasedSerializer<>(
				new SourceQueryStatisticsContainerSerializer(), SourceQueryStatisticsContainer.class
			),
			index++
		);

		Assert.isPremiseValid(index < 5100, "Index count overflow.");
	}

}
