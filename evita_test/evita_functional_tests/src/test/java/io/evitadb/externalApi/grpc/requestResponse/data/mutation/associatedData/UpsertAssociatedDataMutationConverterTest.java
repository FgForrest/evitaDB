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

package io.evitadb.externalApi.grpc.requestResponse.data.mutation.associatedData;

import io.evitadb.api.requestResponse.data.mutation.associatedData.UpsertAssociatedDataMutation;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.data.ComplexDataObjectConverter;
import io.evitadb.dataType.data.DataItemMap;
import io.evitadb.dataType.data.DataItemValue;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaAssociatedDataDataType;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaAssociatedDataValue;
import io.evitadb.externalApi.grpc.generated.GrpcUpsertAssociatedDataMutation;
import io.evitadb.utils.ReflectionLookup;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.QUERY;

@DisplayName("gRPC associated data upsert conversion")
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(QUERY)
class UpsertAssociatedDataMutationConverterTest {

	private static UpsertAssociatedDataMutationConverter converter;

	@BeforeAll
	static void setup() {
		converter = UpsertAssociatedDataMutationConverter.INSTANCE;
	}

	@Test
	void shouldConvertMutation() {
		final UpsertAssociatedDataMutation mutation1 = new UpsertAssociatedDataMutation("labels", Locale.US, "someLabel");
		assertEquals(mutation1, converter.convert(converter.convert(mutation1)));

		final UpsertAssociatedDataMutation mutation2 = new UpsertAssociatedDataMutation("labels", "someLabel");
		assertEquals(mutation2, converter.convert(converter.convert(mutation2)));
	}

	/**
	 * Exercises the request decoder with the JSON member sent by older clients.
	 */
	@Test
	@DisplayName("decodes a JSON-encoded complex value from an upsert request")
	void shouldDecodeJsonAssociatedDataFromOlderClient() {
		final GrpcUpsertAssociatedDataMutation request = GrpcUpsertAssociatedDataMutation.newBuilder()
			.setAssociatedDataName("labels")
			.setAssociatedDataValue(GrpcEvitaAssociatedDataValue.newBuilder()
				.setType(GrpcEvitaAssociatedDataDataType.GrpcEvitaDataType.COMPLEX_DATA_OBJECT)
				.setJsonValue("{\"caption\":\"Front view\"}"))
			.build();

		final UpsertAssociatedDataMutation mutation = converter.convert(request);
		assertEquals("labels", mutation.getAssociatedDataKey().associatedDataName());
		assertEquals(
			new ComplexDataObject(new DataItemMap(Map.of("caption", new DataItemValue("Front view")))),
			mutation.getAssociatedDataValue()
		);
	}

	/**
	 * Restores a record after structured gRPC conversion omits its null property.
	 */
	@Test
	@DisplayName("restores a nullable record component after a structured upsert round trip")
	void shouldRestoreRecordWhenStructuredUpsertOmitsNullComponent() {
		final Label original = new Label("Front view", null);
		final ComplexDataObject serialized = assertInstanceOf(
			ComplexDataObject.class, ComplexDataObjectConverter.getSerializableForm(original)
		);
		final UpsertAssociatedDataMutation mutation = new UpsertAssociatedDataMutation("labels", serialized);
		final UpsertAssociatedDataMutation decoded = converter.convert(converter.convert(mutation));
		final ComplexDataObject decodedValue = assertInstanceOf(
			ComplexDataObject.class, decoded.getAssociatedDataValue()
		);
		assertFalse(assertInstanceOf(DataItemMap.class, decodedValue.root()).getPropertyNames().contains("note"));
		assertEquals(
			original,
			ComplexDataObjectConverter.getOriginalForm(decodedValue, Label.class, ReflectionLookup.NO_CACHE_INSTANCE)
		);
	}

	/**
	 * Structured associated data with an optional note.
	 *
	 * @param text label text
	 * @param note optional note
	 */
	public record Label(@Nonnull String text, @Nullable String note) implements Serializable {
	}
}
