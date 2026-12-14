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

package io.evitadb.externalApi.rest.api.openApi;

import io.swagger.v3.oas.models.media.Schema;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;
import lombok.ToString;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * Represents a value that may take any of several {@link OpenApiSimpleType}s. It translates into an inline
 * {@link Schema} with the `anyOf` keyword, used in place as the type of a single property. Unlike
 * {@link OpenApiUnion}, which is a named type combining registered objects, it may combine a reference to an object
 * with a scalar - for example a constraint container that also accepts the boolean form of a constraint without
 * parameters.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode
@ToString
public class OpenApiAnyOf implements OpenApiSimpleType {

	/**
	 * The types the value may take, in the order a reader tries them.
	 */
	@Nonnull
	private final List<OpenApiSimpleType> types;

	/**
	 * Creates a type of a value that may take any of the passed types.
	 *
	 * @param types the types the value may take, in the order a reader tries them
	 * @return the combined type
	 */
	@Nonnull
	public static OpenApiAnyOf anyOf(@Nonnull OpenApiSimpleType... types) {
		return new OpenApiAnyOf(List.of(types));
	}

	@Nonnull
	@Override
	public Schema<?> toSchema() {
		final Schema<Object> schema = new Schema<>();
		for (OpenApiSimpleType type : this.types) {
			final Schema<?> typeSchema = type.toSchema();
			if (typeSchema.getType() != null) {
				// 3.0 type for request handling, 3.1 type set for the served document - see `OpenApiProperty`
				typeSchema.addType(typeSchema.getType());
			}
			schema.addAnyOfItem(typeSchema);
		}
		return schema;
	}
}
