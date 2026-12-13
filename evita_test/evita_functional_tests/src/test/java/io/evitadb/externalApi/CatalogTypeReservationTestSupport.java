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

package io.evitadb.externalApi;

import io.evitadb.api.CatalogContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSearchMode;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.core.Evita;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.ReferencedEntityPredecessor;
import io.evitadb.exception.InvalidClassifierFormatException;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AnalysisStepInputDescriptors;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AnalysisStepInputDescriptors.Context;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AnalysisStepInputDescriptors.StepInput;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.spi.analysis.AnalysisStepFactory;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.StringUtils;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared assertions for collection names that could collide with catalog API types. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CatalogTypeReservationTestSupport {

	/**
	 * Catalog API templates that can append a suffix to one collection name, including REST's localized variants.
	 * Named-reference fields use the short Page and Strip suffixes. Their types use ReferencePage and ReferenceStrip.
	 */
	private static final Set<String> COLLECTION_SUFFIXES = Set.of(
		"AssociatedData", "AssociatedDataSchemas", "AttributeHistogram", "AttributeSchemas", "Attributes",
		"CompleteParentPointer", "CompleteParentUnion", "DataChunk", "DeleteRequestBody", "ExtraResults",
		"ExtraResultsInScope", "FacetSummary", "GlobalAssociatedData", "GlobalAttributes", "Hierarchy", "Histogram",
		"ListRequestBody", "LocalMutationInputAggregate", "Localized", "LocalizedAssociatedData",
		"LocalizedAssociatedDataForLocale", "LocalizedAttributes", "LocalizedAttributesForLocale",
		"ParentPointer", "ParentUnion", "QueryRequestBody", "RecordPage", "RecordStrip", "Reference",
		"ReferencePage", "ReferenceSchemas", "ReferenceStrip", "ReferenceSummary", "Response", "Schema",
		"SectionedAssociatedData", "SectionedAttributes", "SortableAttributeCompoundSchemas", "UpsertRequest",
		"LocalizedCompleteParentPointer", "LocalizedCompleteParentUnion", "LocalizedDataChunk",
		"LocalizedExtraResults", "LocalizedFacetSummary", "LocalizedHierarchy", "LocalizedHistogram",
		"LocalizedListRequestBody", "LocalizedParentPointer", "LocalizedParentUnion", "LocalizedQueryRequestBody",
		"LocalizedRecordPage", "LocalizedRecordStrip", "LocalizedReferenceSummary", "LocalizedResponse"
	);

	/** Catalog API templates that can join a collection and reference name or use a reference-definition hash. */
	private static final Set<String> COMPOSITE_SUFFIXES = Set.of(
		"AttributeSchemas", "Attributes", "FacetGroupStatistics", "FacetStatistics", "GlobalAttributes", "Hierarchy",
		"HistogramStatistics", "LevelInfo", "LocalizedAttributes", "LocalizedAttributesForLocale",
		"ParentsSiblingsSpecification", "Reference", "ReferenceAttributes", "ReferenceGroupStatistics",
		"ReferencePage", "ReferenceSchema", "ReferenceStrip", "SectionedAttributes", "SortableAttributeCompoundSchemas",
		"LocalizedFacetGroupStatistics", "LocalizedFacetStatistics", "LocalizedHierarchy",
		"LocalizedHistogramStatistics",
		"LocalizedLevelInfo", "LocalizedReference", "LocalizedReferenceGroupStatistics", "LocalizedReferencePage",
		"LocalizedReferenceStrip"
	);

	/** Reviewed composite matches whose prefixes are single PascalCase words and cannot split into two names. */
	private static final Map<String, Set<String>> REVIEWED_COMPOSITE_MATCHES = Map.of(
		"EntityReference", Set.of("Reference"),
		"GlobalAttributes", Set.of("Attributes"),
		"GlobalAttributeSchemas", Set.of("AttributeSchemas")
	);

	/** GraphQL's object variant for the same collection with its hierarchy fields suppressed. */
	private static final String NON_HIERARCHICAL_PREFIX = "NonHierarchical";

	/** Prefix shared by every schema name supplied by the populated fixture. */
	private static final String RESERVATION_FIXTURE_PREFIX = "reservationFixture";

	/** Type names generated from the constraint builders' hashed container and wrapper keys. */
	private static final Pattern CONSTRAINT_TYPE_NAME =
		Pattern.compile("((?:Head|Filter|Order|Require)Container|WrapperObject)[0-9a-f]{1,16}");

	/** Schema-independent wrapper type published by both populated catalog APIs. */
	private static final String REPRODUCED_WRAPPER_TYPE = "WrapperObject273176de57a3dc7b";

	/** Position in front of every capital that is not the first character of a name. */
	private static final Pattern BEFORE_CAPITAL = Pattern.compile("(?<=.)(?=\\p{Lu})");

	/** Parameter types supplied exclusively by installed analysis steps outside the engine artifact. */
	private static final Set<String> EXTENSION_ANALYSIS_PARAMETER_TYPES = extensionAnalysisParameterTypes();

	/**
	 * Adds collections that opt into the conditional data and schema API type families.
	 *
	 * @param evita engine with an empty test catalog
	 * @return the catalog with its feature-enabled schema
	 */
	@Nonnull
	public static CatalogContract populateReservationCatalog(@Nonnull Evita evita) {
		final String prefix = RESERVATION_FIXTURE_PREFIX;
		final String owner = prefix + "Owner";
		final String target = prefix + "Target";
		final String group = prefix + "Group";
		final String reference = prefix + "Link";
		final String globalAttribute = prefix + "Key";
		final String label = prefix + "Label";
		final String rank = prefix + "Rank";
		final String score = prefix + "Score";
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute(globalAttribute, String.class, attribute -> attribute.localized().uniqueGlobally())
				.updateVia(session);
			session.defineEntitySchema(target).withHierarchy().withLocale(Locale.ENGLISH)
				.withAttribute(label, String.class, attribute -> attribute.localized().searchable())
				.updateVia(session);
			session.defineEntitySchema(group).withoutGeneratedPrimaryKey().updateVia(session);
			final EntitySchemaBuilder ownerSchema = session.defineEntitySchema(owner).withGeneratedPrimaryKey()
				.withHierarchy().withLocale(Locale.ENGLISH).withPriceInCurrency(Currency.getInstance("USD"))
				.withGlobalAttribute(globalAttribute)
				.withAttribute(label, String.class, attribute -> attribute.localized().searchable())
				.withAttribute(prefix + "OptionalTags", String[].class, attribute -> attribute.nullable().filterable())
				.withAttribute(rank, Integer.class, attribute -> attribute.filterable().sortable())
				.withAttribute(score, Integer.class, attribute -> attribute.sortable())
				.withSortableAttributeCompound(
					prefix + "Order", AttributeElement.attributeElement(rank), AttributeElement.attributeElement(score)
				)
				.withAssociatedData(prefix + "Text", String.class, data -> data.localized().searchable())
				.withAssociatedData(prefix + "Json", HashMap.class)
				.withReferenceToEntity(reference, target, Cardinality.ZERO_OR_MORE, settings -> settings
					.indexedForFilteringAndPartitioning().faceted().withGroupTypeRelatedToEntity(group)
					.indexedWithComponents(
						ReferenceIndexedComponents.REFERENCED_ENTITY, ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					)
					.searchableThrough(ReferenceSearchMode.COMPOSITION)
					.withAttribute(rank, Integer.class, attribute -> attribute.filterable().sortable())
					.withAttribute(score, Integer.class, attribute -> attribute.sortable())
					.withAttribute(label, String.class, attribute -> attribute.localized().searchable())
					.withSortableAttributeCompound(
						prefix + "Order",
						AttributeElement.attributeElement(rank), AttributeElement.attributeElement(score)
					)
					.withAttribute(
						prefix + "Position", ReferencedEntityPredecessor.class, attribute -> attribute.sortable()
					)
					.bucketed(prefix + "Buckets", null))
				.withReferenceToEntity(prefix + "AlternateLink", group, Cardinality.ZERO_OR_MORE,
					settings -> settings.indexedForFiltering().faceted())
				.withReferenceTo(prefix + "ExternalLink", prefix + "RemoteTarget", Cardinality.ZERO_OR_ONE,
					settings -> settings.indexedForFiltering().withGroupType(prefix + "RemoteGroup"));
			for (final Class<?> type : EvitaDataTypes.getSupportedDataTypes()) {
				if (type != ReferencedEntityPredecessor.class && Serializable.class.isAssignableFrom(type) &&
					EvitaDataTypes.isSupportedAttributeType(type)) {
					ownerSchema.withAttribute(prefix + type.getSimpleName(), type.asSubclass(Serializable.class));
				}
			}
			ownerSchema.updateVia(session);
			session.getEntitySchemaOrThrowException(target).openForWrite()
				.withReflectedReferenceToEntity(prefix + "BackLink", owner, reference).updateVia(session);
		});
		return evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
	}

	/**
	 * Checks catalog types while using the fixture's namespace to identify schema-derived names.
	 *
	 * @param typeNames type names from a populated catalog API schema
	 */
	public static void assertPopulatedCatalogTypeNamesReserved(@Nonnull Collection<String> typeNames) {
		final Collection<String> builtInTypes = new ArrayList<>(typeNames);
		final String fixturePrefix = RESERVATION_FIXTURE_PREFIX.toLowerCase(Locale.ROOT);
		assertTrue(builtInTypes.removeIf(name -> name.toLowerCase(Locale.ROOT).contains(fixturePrefix)),
			"Populated schema must publish types derived from fixture names");
		assertTrue(builtInTypes.contains(REPRODUCED_WRAPPER_TYPE),
			() -> "Populated schema must publish the collision fixture type " + REPRODUCED_WRAPPER_TYPE);
		assertCatalogTypeNamesReserved(builtInTypes);
	}

	/**
	 * Checks direct reservations and reviews every name that can be assembled by a generated type template.
	 *
	 * @param typeNames schema type names registered by the catalog API
	 */
	public static void assertCatalogTypeNamesReserved(@Nonnull Collection<String> typeNames) {
		for (final String typeName : typeNames) {
			if (EXTENSION_ANALYSIS_PARAMETER_TYPES.contains(typeName)) {
				continue;
			}
			final Matcher constraintType = CONSTRAINT_TYPE_NAME.matcher(typeName);
			if (constraintType.matches()) {
				assertCollectionNameReserved(typeName, constraintType.group(1));
			}
			assertCollectionNameReserved(typeName, typeName);
			for (final String suffix : COLLECTION_SUFFIXES) {
				if (typeName.length() > suffix.length() && typeName.endsWith(suffix)) {
					assertCollectionNameReserved(typeName, typeName.substring(0, typeName.length() - suffix.length()));
				}
			}
			if (typeName.startsWith(NON_HIERARCHICAL_PREFIX) && typeName.length() > NON_HIERARCHICAL_PREFIX.length()) {
				assertCollectionNameReserved(typeName, typeName.substring(NON_HIERARCHICAL_PREFIX.length()));
			}
			for (final String suffix : COMPOSITE_SUFFIXES) {
				if (typeName.length() > suffix.length() && typeName.endsWith(suffix)) {
					assertTrue(
						REVIEWED_COMPOSITE_MATCHES.getOrDefault(typeName, Set.of()).contains(suffix),
						() -> "Review the generated composite suffix " + suffix + " for built-in type " + typeName
					);
				}
			}
		}
	}

	/** Finds installed extension parameter types from the same descriptors the catalog schemas publish. */
	@Nonnull
	private static Set<String> extensionAnalysisParameterTypes() {
		final AnalysisStepRegistry registry = AnalysisStepInputDescriptors.getRegistry();
		final CodeSource engineSource = AnalysisStepRegistry.class.getProtectionDomain().getCodeSource();
		final Set<String> extensionSteps = Stream.concat(
				registry.getNormalizingFactories().stream(), registry.getFulltextFactories().stream()
			)
			.filter(factory -> !Objects.equals(engineSource, factory.getClass().getProtectionDomain().getCodeSource()))
			.map(AnalysisStepFactory::getName)
			.collect(Collectors.toSet());
		final Set<String> extensionTypes = new HashSet<>();
		final Set<String> builtInTypes = new HashSet<>();
		for (final Context context : Context.values()) {
			for (final StepInput step : AnalysisStepInputDescriptors.getSteps(context)) {
				if (step.parameters() != null) {
					final Set<String> types = extensionSteps.contains(step.stepName()) ? extensionTypes : builtInTypes;
					types.add(step.parameters().name());
				}
			}
		}
		extensionTypes.removeAll(builtInTypes);
		return Set.copyOf(extensionTypes);
	}

	/**
	 * Asserts that the collection name validator rejects the name as reserved, in its camelCase spelling and in the
	 * spelling split before every capital, which publishes the name itself even when it holds an acronym
	 * (`u_u_i_d` publishes `UUID`).
	 *
	 * @param typeName API type protected by the reservation
	 * @param name collection name that could produce the API type
	 */
	private static void assertCollectionNameReserved(@Nonnull String typeName, @Nonnull String name) {
		final String splitBeforeCapitals = BEFORE_CAPITAL.matcher(name).replaceAll("_").toLowerCase(Locale.ROOT);
		for (final String collectionName : List.of(StringUtils.toCamelCase(name), splitBeforeCapitals)) {
			final InvalidClassifierFormatException exception = assertThrows(
				InvalidClassifierFormatException.class,
				() -> ClassifierUtils.validateCollectionName(collectionName),
				() -> "Built-in catalog API type " + typeName + " must reserve collection name " + collectionName
			);
			assertTrue(exception.getMessage().contains("reserved keyword"), exception::getMessage);
		}
	}
}
