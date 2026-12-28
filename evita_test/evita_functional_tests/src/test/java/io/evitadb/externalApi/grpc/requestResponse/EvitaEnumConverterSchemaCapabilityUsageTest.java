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


package io.evitadb.externalApi.grpc.requestResponse;

import com.google.protobuf.InvalidProtocolBufferException;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.externalApi.grpc.generated.GrpcSchemaCapabilityUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks the wire values and both converter directions for searchable associated data usage.
 */
@Tag(GRPC)
@Tag(MANAGEMENT)
@Tag(FULLTEXT)
@DisplayName("Schema capability usage enum conversion")
class EvitaEnumConverterSchemaCapabilityUsageTest {

	/**
	 * Serializes a row using the new values and verifies the wire tags and decoded domain values.
	 *
	 * @throws InvalidProtocolBufferException if the produced row cannot be parsed
	 */
	@Test
	@DisplayName("Round-trips the searchable associated data row")
	void shouldRoundTripSearchableAssociatedData() throws InvalidProtocolBufferException {
		final GrpcSchemaCapabilityUsage row = GrpcSchemaCapabilityUsage.newBuilder()
			.setElementKind(EvitaEnumConverter.toGrpcSchemaElementKind(ElementKind.ASSOCIATED_DATA))
			.setCapability(EvitaEnumConverter.toGrpcSchemaCapability(Capability.SEARCHABLE))
			.build();
		final GrpcSchemaCapabilityUsage decoded = GrpcSchemaCapabilityUsage.parseFrom(row.toByteArray());
		assertEquals(5, decoded.getElementKindValue());
		assertEquals(10, decoded.getCapabilityValue());
		assertEquals(ElementKind.ASSOCIATED_DATA, EvitaEnumConverter.toSchemaElementKind(decoded.getElementKind()));
		assertEquals(Capability.SEARCHABLE, EvitaEnumConverter.toSchemaCapability(decoded.getCapability()));
	}
}
