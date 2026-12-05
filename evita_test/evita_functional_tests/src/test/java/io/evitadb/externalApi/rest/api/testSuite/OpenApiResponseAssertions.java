/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.externalApi.rest.api.testSuite;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the supported OpenAPI 3.1 response schema constraints against a JSON payload, so that a test fails when a
 * live REST response and the schema the server publishes for it disagree.
 *
 * The check is deliberately strict:
 *
 * - a schema keyword or `format` it does not know fails the check instead of being skipped, so a partial validation
 *   cannot pass unnoticed;
 * - a string of format `int64` must be a signed decimal within the 64-bit range, and an integer of format `int32`
 *   must fit in 32 bits;
 * - a property no applicable schema declares fails once those schemas declare any property, unless
 *   `additionalProperties` admits it;
 * - an explicit `null` fails wherever a declared `type` does not admit `null`.
 */
public final class OpenApiResponseAssertions {

	/** JSON Schema names understood by the kind checks. */
	private static final Set<String> TYPES = Set.of(
		"string", "number", "integer", "boolean", "array", "object", "null"
	);

	/** Assertions evaluated by the walker and annotations that do not constrain the JSON value. */
	private static final Set<String> KEYWORDS = Set.of(
		"$ref", "type", "properties", "required", "additionalProperties", "allOf", "anyOf", "oneOf", "enum",
		"items", "minItems", "maxItems", "minimum", "maximum", "format", "pattern", "description", "title", "default",
		"example", "examples",
		"deprecated", "readOnly", "writeOnly", "discriminator"
	);

	/** A signed decimal integer contains ASCII digits with an optional leading sign. */
	private static final Pattern SIGNED_DECIMAL = Pattern.compile("[+-]?[0-9]+");

	/** A property name that can be appended to a JSON path after a dot without quoting. */
	private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z_0-9-]*");

	/** Utility class. */
	private OpenApiResponseAssertions() {
	}

	/** Returns the JSON 200 response schema, preserving constraints on the reference itself. */
	@Nonnull
	public static JsonNode responseSchema(
		@Nonnull JsonNode document, @Nonnull String route, @Nonnull String method
	) {
		final JsonNode schema = document.path("paths").path(route).path(method)
			.at("/responses/200/content/application~1json/schema");
		assertTrue(schema.isObject() || schema.isBoolean(), method + " " + route + ": missing response schema");
		return schema;
	}

	/** Looks up a required navigation link from an endpoint response to an explicitly declared property. */
	@Nonnull
	public static JsonNode propertySchema(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull String property, @Nonnull String path
	) {
		final List<JsonNode> declarations = new ArrayList<>();
		collectPropertySchemas(document, schema, property, path, declarations, newIdentitySet());
		assertFalse(declarations.isEmpty(), path + ": missing property schema");
		if (declarations.size() == 1) {
			return declarations.getFirst();
		}
		final ObjectNode combined = JsonNodeFactory.instance.objectNode();
		combined.putArray("allOf").addAll(declarations);
		return combined;
	}

	/** Checks the exact published kind and format of an explicitly declared scalar property. */
	public static void assertPropertyFormat(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull String property,
		@Nonnull String path, @Nonnull String type, @Nonnull String format
	) {
		final String propertyPath = path + "." + property;
		final JsonNode declaration = propertySchema(document, schema, property, propertyPath);
		assertEquals(type, declaration.path("type").textValue(), propertyPath + ": declared type");
		assertEquals(format, declaration.path("format").textValue(), propertyPath + ": declared format");
	}

	/** Requires the response value to match the supplied schema and reports every mismatch by JSON path. */
	public static void assertMatches(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value
	) {
		assertMatches(document, schema, value, "$");
	}

	/** Uses the original JSON path when the caller checks part of a response. */
	public static void assertMatches(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path
	) {
		final List<String> mismatches = findMismatches(document, schema, value, path);
		assertTrue(mismatches.isEmpty(), () -> "REST response schema violations:\n" + String.join("\n", mismatches));
	}

	/** Collects response shape mismatches without asserting, for report-only checks. */
	@Nonnull
	public static List<String> findMismatches(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value
	) {
		return findMismatches(document, schema, value, "$");
	}

	/** Collects schema violations before applying the REST requirement to document every named property. */
	@Nonnull
	private static List<String> findMismatches(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path
	) {
		validateSchema(document, schema, path, newIdentitySet());
		final List<String> mismatches = new ArrayList<>();
		final Map<String, ObjectDeclarations> objects = new LinkedHashMap<>();
		checkValue(document, schema, value, path, mismatches, objects);
		objects.forEach((objectPath, declarations) -> declarations.checkUndeclared(objectPath, mismatches));
		return mismatches;
	}

	/** Collects conjunctive property declarations for endpoint navigation. */
	private static void collectPropertySchemas(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull String property, @Nonnull String path,
		@Nonnull List<JsonNode> declarations, @Nonnull Set<JsonNode> visited
	) {
		assertTrue(schema.isObject(), path + ": expected an object schema");
		if (!visited.add(schema)) {
			return;
		}
		assertFalse(schema.has("anyOf") || schema.has("oneOf"), path + ": cannot navigate an alternative");
		if (schema.has("$ref")) {
			collectPropertySchemas(
				document, referenceTarget(document, schema, path), property, path, declarations, visited
			);
		}
		for (final JsonNode member : schema.path("allOf")) {
			collectPropertySchemas(document, member, property, path, declarations, visited);
		}
		final JsonNode declaration = schema.path("properties").get(property);
		if (declaration != null) {
			declarations.add(declaration);
		}
	}

	/** Resolves a local reference without throwing away the referring schema's other keywords. */
	@Nonnull
	private static JsonNode referenceTarget(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull String path
	) {
		final String target = schema.path("$ref").asText();
		assertTrue(target.startsWith("#/"), path + ": expected a local schema reference, got " + target);
		final JsonNode resolved = document.at(target.substring(1));
		assertTrue(resolved.isObject() || resolved.isBoolean(), path + ": unresolved OpenAPI reference: " + target);
		return resolved;
	}

	/** Checks schema forms and references independently of which response properties are present. */
	private static void validateSchema(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull String path, @Nonnull Set<JsonNode> visited
	) {
		assertTrue(schema.isObject() || schema.isBoolean(), path + ": expected a schema object or boolean");
		if (schema.isBoolean() || !visited.add(schema)) {
			return;
		}
		for (final Map.Entry<String, JsonNode> entry : schema.properties()) {
			final String keyword = entry.getKey();
			final JsonNode argument = entry.getValue();
			assertTrue(KEYWORDS.contains(keyword), path + ": unsupported schema keyword " + keyword);
			switch (keyword) {
				case "$ref" -> validateSchema(document, referenceTarget(document, schema, path), path, visited);
				case "type" -> validateType(argument, path);
				case "required" -> assertTrue(
					argument.isArray() &&
						StreamSupport.stream(argument.spliterator(), false).allMatch(JsonNode::isTextual),
					path + ": required must contain property names"
				);
				case "properties" -> {
					assertTrue(argument.isObject(), path + ": properties must be an object");
					for (final Map.Entry<String, JsonNode> property : argument.properties()) {
						validateSchema(document, property.getValue(), path + "." + property.getKey(), visited);
					}
				}
				case "additionalProperties", "items" -> validateSchema(document, argument, path + ".*", visited);
				case "allOf", "anyOf", "oneOf" -> {
					assertTrue(argument.isArray() && !argument.isEmpty(), path + ": " + keyword + " must be nonempty");
					for (final JsonNode member : argument) {
						validateSchema(document, member, path, visited);
					}
				}
				case "enum" -> assertTrue(argument.isArray() && !argument.isEmpty(), path + ": enum must be nonempty");
				case "minimum", "maximum" -> assertTrue(
					argument.isNumber(), path + ": " + keyword + " must be a number"
				);
				case "minItems", "maxItems" -> assertTrue(
					argument.isIntegralNumber() && argument.canConvertToInt() && argument.intValue() >= 0,
					path + ": " + keyword + " must be a nonnegative int"
				);
				case "format" -> {
					assertTrue(argument.isTextual(), path + ": format must be a string");
					validateFormat(schema.path("type"), argument.textValue(), path);
				}
				case "pattern" -> {
					assertTrue(argument.isTextual(), path + ": pattern must be a string");
					Pattern.compile(argument.textValue());
				}
				default -> { /* OpenAPI annotation. */ }
			}
		}
	}

	/** Rejects an unknown or malformed JSON type declaration. */
	private static void validateType(@Nonnull JsonNode declaration, @Nonnull String path) {
		final boolean supported = declaration.isTextual() ?
			TYPES.contains(declaration.textValue()) :
			declaration.isArray() && !declaration.isEmpty() &&
				StreamSupport.stream(declaration.spliterator(), false).allMatch(t -> TYPES.contains(t.asText()));
		assertTrue(supported, path + ": unsupported schema type " + declaration);
	}

	/** Checks that the format name is known and compatible with the declared JSON type. */
	private static void validateFormat(@Nonnull JsonNode type, @Nonnull String format, @Nonnull String path) {
		final String baseType = switch (format) {
			case "int64", "uuid", "locale", "iso-4217", "decimal", "date-time", "date", "local-date-time",
				"local-time", "char", "expression" -> "string";
			case "int32", "int16", "int8" -> "integer";
			case "range" -> "array";
			default -> throw new AssertionError(path + ": unsupported schema format " + format);
		};
		assertTrue(type.isMissingNode() || acceptsType(type, baseType), path + ": " + format + " requires " + baseType);
	}

	/** Checks one JSON value with a fresh set of active references for its instance. */
	private static void checkValue(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects
	) {
		checkConstraints(document, schema, value, path, mismatches, objects, newIdentitySet());
	}

	/** Applies sibling constraints and conjunctive branches to the same instance and tracks its declarations. */
	private static void checkConstraints(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects,
		@Nonnull Set<JsonNode> active
	) {
		if (schema.isBoolean()) {
			if (!schema.booleanValue()) {
				mismatches.add(path + ": value is forbidden by the schema");
			}
			return;
		}
		assertTrue(active.add(schema), path + ": schema recurses without descending into the payload");
		if (schema.has("$ref")) {
			checkConstraints(
				document, referenceTarget(document, schema, path), value, path, mismatches, objects, active
			);
		}
		for (final JsonNode member : schema.path("allOf")) {
			checkConstraints(document, member, value, path, mismatches, objects, active);
		}
		if (schema.has("anyOf")) {
			checkAlternatives(document, schema.path("anyOf"), value, path, mismatches, objects, active, false);
		}
		if (schema.has("oneOf")) {
			checkAlternatives(document, schema.path("oneOf"), value, path, mismatches, objects, active, true);
		}
		checkLocalConstraints(document, schema, value, path, mismatches, objects);
		active.remove(schema);
	}

	/** Checks the assertion keywords on this schema object. */
	private static void checkLocalConstraints(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects
	) {
		final JsonNode type = schema.path("type");
		if (!type.isMissingNode() && !matchesType(type, value)) {
			if (value.isNull()) {
				mismatches.add(path + ": explicit null is forbidden, schema type is " + type);
			} else {
				final String format = schema.has("format") ? " (" + schema.path("format").asText() + ")" : "";
				final String kind = value.isIntegralNumber() ? "integral number" : value.getNodeType().toString();
				mismatches.add(path + ": expected " + type + format + ", got " + kind);
			}
			return;
		}
		if (schema.has("enum")) {
			final JsonNode allowedValues = schema.path("enum");
			if (StreamSupport.stream(allowedValues.spliterator(), false).noneMatch(value::equals)) {
				mismatches.add(path + ": " + value + " is not a member of " + allowedValues);
			}
		}
		checkScalar(schema, value, path, mismatches);
		if (value.isObject()) {
			checkObject(document, schema, value, path, mismatches, objects);
		} else if (value.isArray()) {
			checkArray(document, schema, value, path, mismatches, objects);
		}
	}

	/** Counts alternatives according to anyOf or oneOf and retains the declarations from successful branches. */
	private static void checkAlternatives(
		@Nonnull JsonNode document, @Nonnull JsonNode alternatives, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects,
		@Nonnull Set<JsonNode> active,
		boolean exclusive
	) {
		List<String> closest = null;
		int matches = 0;
		for (final JsonNode alternative : alternatives) {
			final List<String> branch = new ArrayList<>();
			final Map<String, ObjectDeclarations> branchObjects = new LinkedHashMap<>();
			checkConstraints(document, alternative, value, path, branch, branchObjects, active);
			if (branch.isEmpty()) {
				matches++;
				branchObjects.forEach(
					(objectPath, shape) -> objects.merge(objectPath, shape, ObjectDeclarations::merge)
				);
			}
			if (closest == null || branch.size() < closest.size()) {
				closest = branch;
			}
		}
		if (matches == 0) {
			assertTrue(closest != null, path + ": empty schema union");
			mismatches.addAll(closest);
		} else if (exclusive && matches > 1) {
			mismatches.add(path + ": value matches multiple oneOf branches");
		}
	}

	/** Applies required, properties and additionalProperties in their own schema object's scope. */
	private static void checkObject(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects
	) {
		for (final JsonNode name : schema.path("required")) {
			if (!value.has(name.textValue())) {
				mismatches.add(childPath(path, name.textValue()) + ": required property is absent");
			}
		}
		final JsonNode properties = schema.path("properties");
		final ObjectDeclarations declarations = objects.computeIfAbsent(path, ignored -> new ObjectDeclarations(value));
		properties.properties().forEach(property -> declarations.names.add(property.getKey()));
		final JsonNode additional = schema.path("additionalProperties");
		declarations.allowAdditional |= additional.isObject() || additional.asBoolean();
		for (final Map.Entry<String, JsonNode> property : value.properties()) {
			final String propertyPath = childPath(path, property.getKey());
			final JsonNode declared = properties.get(property.getKey());
			if (declared != null) {
				checkValue(document, declared, property.getValue(), propertyPath, mismatches, objects);
			} else if (additional.isObject()) {
				checkValue(document, additional, property.getValue(), propertyPath, mismatches, objects);
			} else if (additional.isBoolean() && !additional.booleanValue()) {
				mismatches.add(propertyPath + ": property is not declared");
			}
		}
	}

	/** Checks array bounds and recursively validates every member against items when that keyword is declared. */
	private static void checkArray(
		@Nonnull JsonNode document, @Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path,
		@Nonnull List<String> mismatches, @Nonnull Map<String, ObjectDeclarations> objects
	) {
		final int size = value.size();
		if (size < schema.path("minItems").asInt(0)) {
			mismatches.add(path + ": " + size + " items is below minItems " + schema.path("minItems"));
		}
		if (size > schema.path("maxItems").asInt(Integer.MAX_VALUE)) {
			mismatches.add(path + ": " + size + " items is above maxItems " + schema.path("maxItems"));
		}
		if (schema.has("items")) {
			for (int i = 0; i < size; i++) {
				checkValue(document, schema.path("items"), value.get(i), path + "[" + i + "]", mismatches, objects);
			}
		}
	}

	/** Checks the `int64` string syntax and range, the `int32` range, the regex `pattern` and the numeric bounds. */
	private static void checkScalar(
		@Nonnull JsonNode schema, @Nonnull JsonNode value, @Nonnull String path, @Nonnull List<String> mismatches
	) {
		final String format = schema.path("format").asText();
		if (value.isTextual()) {
			final String encoded = value.textValue();
			if ("int64".equals(format) && !isLong(encoded)) {
				mismatches.add(path + ": expected a signed decimal int64 string, got " + value);
			}
			if (schema.has("pattern") && !Pattern.compile(schema.path("pattern").asText()).matcher(encoded).find()) {
				mismatches.add(path + ": value does not match pattern " + schema.path("pattern"));
			}
		} else if (value.isNumber()) {
			if (value.isIntegralNumber() && "int32".equals(format) && !value.canConvertToInt()) {
				mismatches.add(path + ": expected a signed int32 number, got " + value);
			}
			checkNumericBound(value, schema.path("minimum"), "minimum", path, mismatches);
			checkNumericBound(value, schema.path("maximum"), "maximum", path, mismatches);
		}
	}

	/** Applies a declared inclusive numeric bound. */
	private static void checkNumericBound(
		@Nonnull JsonNode value, @Nonnull JsonNode bound, @Nonnull String keyword, @Nonnull String path,
		@Nonnull List<String> mismatches
	) {
		if (bound.isNumber()) {
			final int comparison = value.decimalValue().compareTo(bound.decimalValue());
			if ("minimum".equals(keyword) ? comparison < 0 : comparison > 0) {
				mismatches.add(path + ": " + value + " violates " + keyword + " " + bound);
			}
		}
	}

	/** Checks the ASCII decimal syntax and both bounds of a Java long. */
	private static boolean isLong(@Nonnull String value) {
		if (!SIGNED_DECIMAL.matcher(value).matches()) {
			return false;
		}
		try {
			Long.parseLong(value);
			return true;
		} catch (NumberFormatException ignored) {
			return false;
		}
	}

	/** Checks the response value against the schema's declared JSON type or type set. */
	private static boolean matchesType(@Nonnull JsonNode type, @Nonnull JsonNode value) {
		return switch (value.getNodeType()) {
			case STRING -> acceptsType(type, "string");
			case NUMBER -> acceptsType(type, "number") || (value.isIntegralNumber() && acceptsType(type, "integer"));
			case BOOLEAN -> acceptsType(type, "boolean");
			case ARRAY -> acceptsType(type, "array");
			case OBJECT -> acceptsType(type, "object");
			case NULL -> acceptsType(type, "null");
			default -> false;
		};
	}

	/** Checks both the single and array forms of the type keyword. */
	private static boolean acceptsType(@Nonnull JsonNode declaredType, @Nonnull String type) {
		if (declaredType.isTextual()) {
			return type.equals(declaredType.textValue());
		}
		for (final JsonNode alternative : declaredType) {
			if (type.equals(alternative.textValue())) {
				return true;
			}
		}
		return false;
	}

	/** Tracks references by node identity, including distinct schemas with identical contents. */
	@Nonnull
	private static Set<JsonNode> newIdentitySet() {
		return Collections.newSetFromMap(new IdentityHashMap<>());
	}

	/** Renders a property path without confusing literal dots and brackets for navigation. */
	@Nonnull
	private static String childPath(@Nonnull String parent, @Nonnull String field) {
		return IDENTIFIER.matcher(field).matches() ?
			parent + "." + field : parent + "[" + JsonNodeFactory.instance.textNode(field) + "]";
	}

	/** Tracks documented property names across the constraints applying to one object instance. */
	private static final class ObjectDeclarations {

		/** The actual object being checked. */
		private final JsonNode value;

		/** Properties introduced by this schema or a matching composed schema. */
		private final Set<String> names = new LinkedHashSet<>();

		/** Whether the schema explicitly allows dictionary entries outside the named properties. */
		private boolean allowAdditional;

		/** Starts tracking the declarations for a JSON object at one payload path. */
		private ObjectDeclarations(@Nonnull JsonNode value) {
			this.value = value;
		}

		/** Combines declarations from applicable schema branches for the same object. */
		@Nonnull
		private ObjectDeclarations merge(@Nonnull ObjectDeclarations other) {
			this.names.addAll(other.names);
			this.allowAdditional |= other.allowAdditional;
			return this;
		}

		/** Requires all fields of a named response object to be documented. */
		private void checkUndeclared(@Nonnull String path, @Nonnull List<String> mismatches) {
			if (!this.allowAdditional && !this.names.isEmpty()) {
				for (final Map.Entry<String, JsonNode> field : this.value.properties()) {
					final String diagnostic = childPath(path, field.getKey()) + ": property is not declared";
					if (!this.names.contains(field.getKey()) && !mismatches.contains(diagnostic)) {
						mismatches.add(diagnostic);
					}
				}
			}
		}
	}
}
