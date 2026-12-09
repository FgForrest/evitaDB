/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.externalApi.rest.api.openApi;

import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.Yaml31;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectWriter;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Writes object representation of OpenAPI schema as YAML string.
 *
 * @author Martin Veska (veska@fg.cz), FG Forrest a.s. (c) 2022
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class OpenApiWriter {

	/**
	 * Writes an OpenAPI object as YAML.
	 *
	 * @param openApi the OpenAPI object to serialize
	 * @param outputStream the destination for the YAML document
	 * @throws IOException if serialization or writing fails
	 */
	public static void toYaml(@Nonnull Object openApi, @Nonnull OutputStream outputStream) throws IOException {
		write(Yaml31.pretty(), openApi, outputStream);
	}

	/**
	 * Writes an OpenAPI object as JSON.
	 *
	 * @param openApi the OpenAPI object to serialize
	 * @param outputStream the destination for the JSON document
	 * @throws IOException if serialization or writing fails
	 */
	public static void toJson(@Nonnull Object openApi, @Nonnull OutputStream outputStream) throws IOException {
		write(Json31.pretty(), openApi, outputStream);
	}

	/**
	 * Preserves the checked I/O failure contract when Swagger uses Jackson 3.
	 *
	 * @param writer the Swagger writer for the requested format
	 * @param openApi the OpenAPI object to serialize
	 * @param outputStream the destination for the document
	 * @throws IOException if serialization or writing fails
	 */
	private static void write(
		@Nonnull ObjectWriter writer, @Nonnull Object openApi, @Nonnull OutputStream outputStream
	) throws IOException {
		try {
			writer.writeValue(outputStream, openApi);
		} catch (JacksonException ex) {
			throw new IOException(ex.getMessage(), ex);
		}
	}
}
