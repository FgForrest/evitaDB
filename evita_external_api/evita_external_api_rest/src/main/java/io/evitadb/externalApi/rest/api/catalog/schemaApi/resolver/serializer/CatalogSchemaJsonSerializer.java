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

package io.evitadb.externalApi.rest.api.catalog.schemaApi.resolver.serializer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.evitadb.api.requestResponse.schema.AttributeSchemaProvider;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.externalApi.api.catalog.model.VersionedDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.CatalogSchemaDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.NamedSchemaDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.resolver.FulltextSchemaConverter;
import io.evitadb.externalApi.rest.api.resolver.serializer.ObjectJsonSerializer;
import io.evitadb.externalApi.rest.io.RestHandlingContext;
import io.evitadb.utils.CollectionUtils;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static io.evitadb.externalApi.api.ExternalApiNamingConventions.PROPERTY_NAME_NAMING_CONVENTION;

/**
 * Handles serializing of {@link CatalogSchemaContract} into JSON structure
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@Slf4j
public class CatalogSchemaJsonSerializer extends SchemaJsonSerializer {

	@Nonnull
	private final EntitySchemaJsonSerializer entitySchemaJsonSerializer;

	public CatalogSchemaJsonSerializer(@Nonnull RestHandlingContext restHandlingContext) {
		super(new ObjectJsonSerializer(restHandlingContext.getObjectMapper()));
		this.entitySchemaJsonSerializer = new EntitySchemaJsonSerializer(restHandlingContext);
	}

	/**
	 * Serializes the given catalog schema into a `JsonNode`.
	 *
	 * @return the serialized catalog schema
	 */
	public JsonNode serialize(@Nonnull CatalogSchemaContract catalogSchema,
							  @Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher,
	                          @Nonnull Set<String> entityTypes) {
		final ObjectNode rootNode = this.objectJsonSerializer.objectNode();

		rootNode.putIfAbsent(VersionedDescriptor.VERSION.name(), this.objectJsonSerializer.serializeObject(catalogSchema.version()));
		rootNode.putIfAbsent(NamedSchemaDescriptor.NAME.name(), this.objectJsonSerializer.serializeObject(catalogSchema.getName()));
		rootNode.set(NamedSchemaDescriptor.NAME_VARIANTS.name(), serializeNameVariants(catalogSchema.getNameVariants()));
		putOptionalText(rootNode, NamedSchemaDescriptor.DESCRIPTION.name(), catalogSchema.getDescription());

		serializeConflictResolution(
			rootNode,
			CatalogSchemaDescriptor.CONFLICT_RESOLUTION.name(),
			catalogSchema.getConflictResolution().orElse(null)
		);

		rootNode.set(CatalogSchemaDescriptor.ATTRIBUTES.name(), serializeAttributeSchemas(catalogSchema));
		rootNode.set(CatalogSchemaDescriptor.ENTITY_SCHEMAS.name(), serializeEntitySchemas(entitySchemaFetcher, entityTypes));

		rootNode.set(
			CatalogSchemaDescriptor.FULLTEXT_LANGUAGES.name(),
			serializeFulltextDeclarations(
				catalogSchema.getFulltextLanguages().values().stream().map(FulltextSchemaConverter::language).toList()
			)
		);
		rootNode.set(
			CatalogSchemaDescriptor.FULLTEXT_RESOURCES.name(),
			serializeFulltextDeclarations(
				catalogSchema.getFulltextResources().values().stream().map(FulltextSchemaConverter::resource).toList()
			)
		);
		rootNode.set(
			CatalogSchemaDescriptor.FULLTEXT_ANALYZERS.name(),
			serializeFulltextDeclarations(
				catalogSchema.getFulltextAnalyzers().values().stream().map(FulltextSchemaConverter::analyzer).toList()
			)
		);
		return rootNode;
	}

	/**
	 * Serializes fulltext declarations with DTO ordering and REST's scalar encoding for 64-bit integers.
	 *
	 * @param declarations ordered fulltext declarations from the shared converter
	 * @return the encoded declaration array
	 */
	@Nonnull
	private JsonNode serializeFulltextDeclarations(@Nonnull List<Map<String, Object>> declarations) {
		return this.objectJsonSerializer.serializeDto(encodeFulltextLongs(declarations));
	}

	/**
	 * Sends 64-bit values, including primitive array elements, through the REST scalar serializer.
	 *
	 * @param value value in a fulltext declaration, including null for an inherited phase
	 * @return the declaration value with its 64-bit scalars encoded as JSON strings
	 */
	@Nullable
	private Object encodeFulltextLongs(@Nullable Object value) {
		if (value instanceof Map<?, ?> map) {
			final Map<Object, Object> encoded = CollectionUtils.createLinkedHashMap(map.size());
			map.forEach((key, element) -> encoded.put(key, encodeFulltextLongs(element)));
			return encoded;
		}
		if (value instanceof List<?> list) {
			return list.stream().map(this::encodeFulltextLongs).toList();
		}
		if (value instanceof Long || value instanceof Long[] || value instanceof long[]) {
			return this.objectJsonSerializer.serializeObject(value);
		}
		return value;
	}

	@Nonnull
	protected ObjectNode serializeAttributeSchemas(@Nonnull AttributeSchemaProvider<GlobalAttributeSchemaContract> globalAttributeSchemaProvider) {
		final Collection<GlobalAttributeSchemaContract> globalAttributeSchemas = globalAttributeSchemaProvider.getAttributes().values();

		final ObjectNode attributeSchemasMap = this.objectJsonSerializer.objectNode();
		if (!globalAttributeSchemas.isEmpty()) {
			globalAttributeSchemas.forEach(globalAttributeSchema -> attributeSchemasMap.set(
				globalAttributeSchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION),
				serializeAttributeSchema(globalAttributeSchema)
			));
		}

		return attributeSchemasMap;
	}

	@Nonnull
	private ObjectNode serializeEntitySchemas(@Nonnull Function<String, EntitySchemaContract> entitySchemaFetcher,
	                                          @Nonnull Set<String> entityTypes) {
		final ObjectNode entitySchemasMap = this.objectJsonSerializer.objectNode();
		if (!entityTypes.isEmpty()) {
			entityTypes.stream()
				.map(entitySchemaFetcher)
				.forEach(entitySchema -> entitySchemasMap.set(
					entitySchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION),
					this.entitySchemaJsonSerializer.serialize(
						entitySchema,
						entitySchemaFetcher
					)
				));
		}

		return entitySchemasMap;
	}

}
