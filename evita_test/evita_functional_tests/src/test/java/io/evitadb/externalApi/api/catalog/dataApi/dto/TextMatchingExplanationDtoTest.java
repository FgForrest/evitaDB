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

package io.evitadb.externalApi.api.catalog.dataApi.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.TextMatchingExplanationDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.extraResult.TextMatchingExplanationSamples.*;
import static io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.PublishedEnumNames.publishedEnumName;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.utils.CollectionUtils.createHashSet;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the JSON DTO and the descriptor contract against the API record. */
@Tag(EXTERNAL_API)
@Tag(QUERY)
@DisplayName("Text-matching explanation DTO")
@Tag(FULLTEXT)
class TextMatchingExplanationDtoTest {
	/** Unconfigured mapper, like the REST one; null omission comes from the DTO's own annotations. */
	private static final ObjectMapper MAPPER = new ObjectMapper();

	/** Walks every component of each fixture and checks the corresponding DTO value. */
	@Test
	@DisplayName("Converts every component and preserves list order")
	void shouldConvertEveryTextMatchingComponent() throws ReflectiveOperationException {
		for (final TextMatchingExplanation sample : List.of(complete(), sparse(), zeroes(), sparseWithPreparation())) {
			assertMatchingComponents(sample, TextMatchingExplanationDto.from(sample));
		}
	}

	/** Checks omitted properties and retained zero values, including properties within preparation. */
	@Test
	@DisplayName("Omits nulls and retains measured zero values")
	void shouldWriteNullableTextMatchingValues() throws ReflectiveOperationException {
		final Set<String> nullableProperties = Stream.concat(
				Stream.of(TextMatchingExplanation.class),
				Arrays.stream(TextMatchingExplanation.class.getDeclaredClasses()).filter(Class::isRecord)
			)
			.flatMap(type -> Arrays.stream(type.getRecordComponents())
				.filter(component -> component.isAnnotationPresent(Nullable.class))
				.map(component -> type.getSimpleName() + "." + component.getName()))
			.collect(Collectors.toSet());
		final Set<String> absent = createHashSet(nullableProperties.size());
		final Set<String> present = createHashSet(nullableProperties.size());
		for (final TextMatchingExplanation sample : List.of(sparse(), sparseWithPreparation())) {
			assertNullableJsonValues(sample, MAPPER.valueToTree(TextMatchingExplanationDto.from(sample)),
				absent, present, false);
		}
		final TextMatchingExplanation zeroValues = zeroes();
		assertNullableJsonValues(zeroValues, MAPPER.valueToTree(TextMatchingExplanationDto.from(zeroValues)),
			absent, present, true);
		assertEquals(nullableProperties, absent, "Each nullable property needs an omission case");
		assertEquals(nullableProperties, present, "Each nullable property needs a present case in zeroes()");
	}

	/** Compares the same locale supplied to Jackson through the API and DTO record types. */
	@Test
	@DisplayName("Writes the locale as a BCP 47 language tag")
	void shouldUseLanguageTagForSearchLocale() {
		final TextMatchingExplanation sample = complete();
		final JsonNode raw = MAPPER.valueToTree(sample);
		final JsonNode converted = MAPPER.valueToTree(TextMatchingExplanationDto.from(sample));
		assertEquals("cs_CZ", raw.at("/searches/0/locale").textValue());
		assertEquals("cs-CZ", converted.at("/searches/0/locale").textValue());
	}

	/** Checks explicit names for nested enums and the default for enums already shared by the APIs. */
	@Test
	@DisplayName("Publishes distinctive names for the text-matching enums")
	void shouldResolvePublishedTextMatchingEnumNames() {
		for (final Class<?> nested : TextMatchingExplanation.class.getDeclaredClasses()) {
			if (nested.isEnum()) {
				assertEquals("TextMatching" + nested.getSimpleName(), publishedEnumName(nested));
			}
		}
		for (final Class<?> shared :
			List.of(Scope.class, FulltextFieldKind.class, FulltextTermExactness.class, FulltextVariantOrigin.class)) {
			assertEquals(shared.getSimpleName(), publishedEnumName(shared));
		}
	}

	/** Finds all nested API records, including additions, and checks their DTO and descriptor counterparts. */
	@Test
	@DisplayName("Keeps the DTO component order and descriptor nullability aligned with the API")
	void shouldKeepDescriptorsAlignedWithTextMatchingRecords() throws ReflectiveOperationException {
		assertMatchingDescriptor(
			TextMatchingExplanation.class, TextMatchingExplanationDto.class, TextMatchingExplanationDescriptor.THIS
		);
		for (final Class<?> apiType : TextMatchingExplanation.class.getDeclaredClasses()) {
			if (apiType.isRecord()) {
				final Class<?> dtoType = Arrays.stream(TextMatchingExplanationDto.class.getDeclaredClasses())
					.filter(type -> type.getSimpleName().equals(apiType.getSimpleName() + "Dto"))
					.findFirst()
					.orElseThrow(() -> new AssertionError("Missing DTO for " + apiType.getSimpleName()));
				final Class<?> descriptorType = Arrays.stream(
						TextMatchingExplanationDescriptor.class.getDeclaredClasses()
					)
					.filter(type -> type.getSimpleName().equals(apiType.getSimpleName() + "Descriptor"))
					.findFirst()
					.orElseThrow(() -> new AssertionError("Missing descriptor for " + apiType.getSimpleName()));
				final ObjectDescriptor descriptor = (ObjectDescriptor) descriptorType.getField("THIS").get(null);
				assertMatchingDescriptor(apiType, dtoType, descriptor);
			}
		}
	}

	/**
	 * Compares records by named accessors, lists by position, and locales by language tag.
	 *
	 * @param expected source record component or list entry
	 * @param actual corresponding value from the DTO
	 * @throws ReflectiveOperationException when an accessor is missing or cannot be invoked
	 */
	private static void assertMatchingComponents(@Nullable Object expected, @Nullable Object actual)
		throws ReflectiveOperationException {
		switch (expected) {
			case Record source -> {
				final Record dto = assertInstanceOf(Record.class, actual);
				for (final RecordComponent component : source.getClass().getRecordComponents()) {
					assertMatchingComponents(
						component.getAccessor().invoke(source),
						dto.getClass().getMethod(component.getName()).invoke(dto)
					);
				}
			}
			case List<?> source -> {
				final List<?> dto = assertInstanceOf(List.class, actual);
				assertEquals(source.size(), dto.size());
				for (int i = 0; i < source.size(); i++) {
					assertMatchingComponents(source.get(i), dto.get(i));
				}
			}
			case Locale locale -> assertEquals(locale.toLanguageTag(), actual);
			case null, default -> assertEquals(expected, actual);
		}
	}

	/**
	 * Walks serialized records and collects omitted properties and properties populated in the zeroes sample.
	 *
	 * @param source API record whose components describe the JSON keys
	 * @param json JSON produced from the corresponding DTO record
	 * @param absent qualified property names absent from JSON
	 * @param present qualified property names observed as populated in the zeroes sample
	 * @param expectDefaults whether populated nullable scalars must have their fixture defaults
	 * @throws ReflectiveOperationException when an accessor cannot be invoked
	 */
	private static void assertNullableJsonValues(
		@Nonnull Record source,
		@Nonnull JsonNode json,
		@Nonnull Set<String> absent,
		@Nonnull Set<String> present,
		boolean expectDefaults
	) throws ReflectiveOperationException {
		assertTrue(json.isObject(), json::toString);
		for (final RecordComponent component : source.getClass().getRecordComponents()) {
			final String property = source.getClass().getSimpleName() + "." + component.getName();
			final Object value = component.getAccessor().invoke(source);
			final String name = component.getName();
			final boolean nullable = component.isAnnotationPresent(Nullable.class);
			if (nullable && value == null) {
				assertFalse(json.has(name), property);
				absent.add(property);
				continue;
			}
			final JsonNode node = json.path(name);
			assertTrue(json.hasNonNull(name), property);
			if (nullable && expectDefaults) {
				switch (value) {
					case Record ignored -> assertTrue(node.isObject(), property);
					case Locale ignored -> assertEquals("cs-CZ", node.textValue(), property);
					case Enum<?> item -> assertEquals(item.getDeclaringClass().getEnumConstants()[0].name(),
						node.textValue(), property);
					case Long ignored -> assertTrue(node.isIntegralNumber() && node.longValue() == 0L, property);
					case Boolean ignored -> assertTrue(node.isBoolean() && !node.booleanValue(), property);
					case String ignored -> assertEquals("", node.textValue(), property);
					default -> fail("No zero-value check for " + property);
				}
				present.add(property);
			}
			if (value instanceof Record record) {
				assertNullableJsonValues(record, node, absent, present, expectDefaults);
			} else if (value instanceof List<?> list) {
				assertTrue(node.isArray(), property);
				assertEquals(list.size(), node.size(), property);
				for (int i = 0; i < list.size(); i++) {
					if (list.get(i) instanceof Record record) {
						assertNullableJsonValues(record, node.get(i), absent, present, expectDefaults);
					}
				}
			}
		}
	}

	/**
	 * Compares a descriptor's property set and nullability with the two record declarations.
	 *
	 * @param apiType engine record that defines the component names and presence
	 * @param dtoType DTO record that defines the serialized component order
	 * @param descriptor shared schema definition
	 */
	private static void assertMatchingDescriptor(
		@Nonnull Class<?> apiType, @Nonnull Class<?> dtoType, @Nonnull ObjectDescriptor descriptor
	) {
		final RecordComponent[] components = apiType.getRecordComponents();
		final List<String> componentNames = Arrays.stream(components).map(RecordComponent::getName).toList();
		final String publishedName = apiType == TextMatchingExplanation.class ?
			apiType.getSimpleName() : "TextMatching" + apiType.getSimpleName();
		assertEquals(publishedName, descriptor.name());
		final RecordComponent[] dtoComponents = dtoType.getRecordComponents();
		assertEquals(componentNames, Arrays.stream(dtoComponents).map(RecordComponent::getName).toList());
		assertEquals(Set.copyOf(componentNames),
			descriptor.staticProperties().stream().map(PropertyDescriptor::name).collect(Collectors.toSet()));
		for (int i = 0; i < components.length; i++) {
			final RecordComponent component = components[i];
			final PropertyDescriptor property = descriptor.staticProperties().stream()
				.filter(candidate -> candidate.name().equals(component.getName()))
				.findFirst().orElseThrow();
			final boolean nullable = component.isAnnotationPresent(Nullable.class);
			assertEquals(nullable, dtoComponents[i].isAnnotationPresent(Nullable.class), property.name());
			assertNotNull(property.type(), property.name());
			assertEquals(!nullable, property.type().nonNull(), property.name());
		}
	}
}
