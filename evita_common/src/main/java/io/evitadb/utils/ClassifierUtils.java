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

package io.evitadb.utils;

import io.evitadb.dataType.ClassifierType;
import io.evitadb.exception.InvalidClassifierFormatException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Helper methods for manipulating classifiers (entity types, attribute names, reference names, ...).
 * This is mainly because we don't want to wrap string classifiers to self-validating value object because it would
 * introduce many inconveniences in API.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ClassifierUtils {

	/**
	 * Keywords that cannot be used as classifiers because it would introduce ambiguity somewhere.
	 * Keywords must be written in camel case, validating method will check all cases.
	 */
	private static final Map<ClassifierType, Set<String>> RESERVED_KEYWORDS = Map.of(
		ClassifierType.SERVER_NAME,
		Set.of(),
		ClassifierType.CATALOG,
		Set.of(
			"system" // would collide with special system API endpoints for managing evitaDB
		),
		ClassifierType.ENTITY,
		Set.of(
			"catalog", // catalog queries in GraphQL, would collide with entity types
			"entity", // unknown single entity query in GraphQL/REST API, would collide with entity types
			"schema" // would collide with internal schema endpoints in REST API
		),
		ClassifierType.ATTRIBUTE,
		Set.of(
			"primaryKey", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"locale", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"priceValidIn", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"priceValidInNow", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"priceInCurrency", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"priceInPriceList", // argument in single entity query in GraphQL/REST API, would collide with attributes
			"entityBodyContent", // argument in single entity query in REST API, would collide with attributes
			"associatedDataContent", // argument in single entity query in REST API, would collide with attributes
			"associatedDataContentAll", // argument in single entity query in REST API, would collide with attributes
			"attributeContent", // argument in single entity query in REST API, would collide with attributes
			"attributeContentAll", // argument in single entity query in REST API, would collide with attributes
			"referenceContent", // argument in single entity query in REST API, would collide with attributes
			"referenceContentAll", // argument in single entity query in REST API, would collide with attributes
			"priceContent", // argument in single entity query in REST API, would collide with attributes
			"dataInLocales" // argument in single entity query in REST API, would collide with attributes
		),
		ClassifierType.REFERENCE_ATTRIBUTE,
		Set.of(),
		ClassifierType.REFERENCE,
		Set.of(
			"primaryKey", // field in entity object in GraphQL/REST API, would collide with references
			"locale", // field in entity object in GraphQL/REST API, would collide with references
			"type", // field in entity object in GraphQL/REST API, would collide with references
			"price", // field in entity object in GraphQL/REST API, would collide with references
			"priceForSale", // field in entity object in GraphQL/REST API, would collide with references
			"prices", // field in entity object in GraphQL/REST API, would collide with references
			"attributes", // field in entity object in GraphQL/REST API, would collide with references
			"associatedData", // field in entity object in GraphQL/REST API, would collide with references
			"self" // field in hierarchy parents and statistics extra result in GraphQL API, would collide with hierarchy references
		)
	);

	/**
	 * Collection names that would collide with built-in catalog API types, directly or through generated types.
	 *
	 * The guards `CatalogGraphQLTypeReservationTest` and `CatalogRestTypeReservationTest` build both catalog APIs and
	 * fail when a published built-in type name is missing here: the list follows the published types, and a new API
	 * type name belongs here as soon as a guard reports it.
	 */
	private static final Set<String> CATALOG_API_RESERVED_COLLECTION_NAMES = Set.of(
		// Fixed catalog GraphQL and REST types share the collection type namespace.
		"accompanyingPrices",
		"allowCurrencyInEntitySchemaMutation",
		"allowCurrencyInEntitySchemaMutationInput",
		"allowEvolutionModeInCatalogSchemaMutation",
		"allowEvolutionModeInCatalogSchemaMutationInput",
		"allowEvolutionModeInEntitySchemaMutation",
		"allowEvolutionModeInEntitySchemaMutationInput",
		"allowLocaleInEntitySchemaMutation",
		"allowLocaleInEntitySchemaMutationInput",
		"analysisStep",
		"any",
		"applyDeltaAttributeMutation",
		"applyDeltaAttributeMutationInput",
		"associatedDataScalar",
		"associatedDataSchema",
		"attributeElement",
		"attributeFilterAccelerator",
		"attributeInheritanceBehavior",
		"attributeMutationInputAggregate",
		"attributeMutationUnion",
		"attributeSchema",
		"attributeSchemaUnion",
		"attributeUniquenessType",
		"baseHistogram",
		"bigDecimal",
		"boolean",
		"captureArea",
		"cardinality",
		"catalogDataMutationUnion",
		"catalogEvolutionMode",
		"catalogSchema",
		"catalogSchemaMutationUnion",
		"changeCaptureContent",
		"changeCatalogCapture",
		"changeCatalogCaptureCriteria",
		"changeCatalogCaptureRequest",
		"classifierType",
		"collection",
		"conflictPolicy",
		"conflictResolution",
		"conflictResolutionOverride",
		"containerType",
		"createAssociatedDataSchemaMutation",
		"createAssociatedDataSchemaMutationInput",
		"createAttributeSchemaMutation",
		"createAttributeSchemaMutationInput",
		"createCatalogSchemaMutation",
		"createEntitySchemaMutation",
		"createEntitySchemaMutationInput",
		"createFulltextAnalyzerSchemaMutation",
		"createFulltextAnalyzerSchemaMutationInput",
		"createFulltextLanguageSchemaMutation",
		"createFulltextLanguageSchemaMutationInput",
		"createFulltextResourceSchemaMutation",
		"createFulltextResourceSchemaMutationInput",
		"createGlobalAttributeSchemaMutation",
		"createGlobalAttributeSchemaMutationInput",
		"createReferenceSchemaMutation",
		"createReferenceSchemaMutationInput",
		"createReflectedReferenceSchemaMutation",
		"createReflectedReferenceSchemaMutationInput",
		"createSortableAttributeCompoundSchemaMutation",
		"createSortableAttributeCompoundSchemaMutationInput",
		"currency",
		"dataChunk",
		"dataChunkType",
		"dataSite",
		"dateTimeRange",
		"disallowCurrencyInEntitySchemaMutation",
		"disallowCurrencyInEntitySchemaMutationInput",
		"disallowEvolutionModeInCatalogSchemaMutation",
		"disallowEvolutionModeInCatalogSchemaMutationInput",
		"disallowEvolutionModeInEntitySchemaMutation",
		"disallowEvolutionModeInEntitySchemaMutationInput",
		"disallowLocaleInEntitySchemaMutation",
		"disallowLocaleInEntitySchemaMutationInput",
		"entityAttributeSchema",
		"entityExistence",
		"entityReference",
		"entityRemoveMutation",
		"entitySchema",
		"entitySchemas",
		"entityUpsertMutation",
		"error",
		"evitaMutation",
		"evolutionMode",
		"facetRequestImpact",
		"facetStatistics",
		"formulaPlan",
		"fulltextAnalysisPhases",
		"fulltextAnalyzerSchema",
		"fulltextLanguageAnalysisPhases",
		"fulltextLanguageSchema",
		"fulltextResourceContent",
		"fulltextResourceKind",
		"fulltextResourceSchema",
		"genericChangeCatalogCapture",
		"globalAttributeSchema",
		"globalAttributeSchemas",
		"globalAttributeUniquenessType",
		"globalEntity",
		"granularConflictPolicy",
		"histogram",
		"histogramBehavior",
		"histogramBucket",
		"inputAnalysisStep",
		"inputAttributeElement",
		"inputConflictResolution",
		"inputFulltextAnalysisPhases",
		"inputFulltextCzechStemmingAnalysisStepParameters",
		"inputFulltextEnglishStemmingAnalysisStepParameters",
		"inputFulltextGermanStemmingAnalysisStepParameters",
		"inputFulltextLanguageAnalysisPhases",
		"inputFulltextPolishStemmingAnalysisStepParameters",
		"inputFulltextRemoveCharactersAnalysisStepParameters",
		"inputFulltextResourceContent",
		"inputFulltextRomanianStemmingAnalysisStepParameters",
		"inputFulltextSlovakStemmingAnalysisStepParameters",
		"inputFulltextStemmingAnalysisStepParameters",
		"inputFulltextStopWordsAnalysisStepParameters",
		"inputFulltextSynonymsAnalysisStepParameters",
		"inputFulltextTextStep",
		"inputFulltextWordSplittingStep",
		"inputFulltextWordsStep",
		"inputRemoveCharactersAnalysisStepParameters",
		"inputScopedAttributeFilterAccelerators",
		"inputScopedAttributeUniquenessType",
		"inputScopedBucketedPartially",
		"inputScopedFacetedPartially",
		"inputScopedGlobalAttributeUniquenessType",
		"inputScopedHistogramIndexDefinition",
		"inputScopedReferenceIndexType",
		"inputScopedReferenceIndexedComponents",
		"inputScopedReferenceSearchMode",
		"inputSynonymGroup",
		"insertReferenceMutation",
		"insertReferenceMutationInput",
		"int",
		"localCatalogSchemaMutationInputAggregate",
		"localCatalogSchemaMutationUnion",
		"localEntitySchemaMutationInputAggregate",
		"localEntitySchemaMutationUnion",
		"localMutationUnion",
		"locale",
		"long",
		"modifyAssociatedDataSchemaDeprecationNoticeMutation",
		"modifyAssociatedDataSchemaDeprecationNoticeMutationInput",
		"modifyAssociatedDataSchemaDescriptionMutation",
		"modifyAssociatedDataSchemaDescriptionMutationInput",
		"modifyAssociatedDataSchemaNameMutation",
		"modifyAssociatedDataSchemaNameMutationInput",
		"modifyAssociatedDataSchemaTypeMutation",
		"modifyAssociatedDataSchemaTypeMutationInput",
		"modifyAttributeSchemaDefaultValueMutation",
		"modifyAttributeSchemaDefaultValueMutationInput",
		"modifyAttributeSchemaDeprecationNoticeMutation",
		"modifyAttributeSchemaDeprecationNoticeMutationInput",
		"modifyAttributeSchemaDescriptionMutation",
		"modifyAttributeSchemaDescriptionMutationInput",
		"modifyAttributeSchemaNameMutation",
		"modifyAttributeSchemaNameMutationInput",
		"modifyAttributeSchemaTypeMutation",
		"modifyAttributeSchemaTypeMutationInput",
		"modifyCatalogSchemaConflictResolutionMutation",
		"modifyCatalogSchemaConflictResolutionMutationInput",
		"modifyCatalogSchemaDescriptionMutation",
		"modifyCatalogSchemaDescriptionMutationInput",
		"modifyCatalogSchemaMutation",
		"modifyCatalogSchemaNameMutation",
		"modifyEntitySchemaConflictResolutionMutation",
		"modifyEntitySchemaConflictResolutionMutationInput",
		"modifyEntitySchemaDeprecationNoticeMutation",
		"modifyEntitySchemaDeprecationNoticeMutationInput",
		"modifyEntitySchemaDescriptionMutation",
		"modifyEntitySchemaDescriptionMutationInput",
		"modifyEntitySchemaMutation",
		"modifyEntitySchemaMutationInput",
		"modifyEntitySchemaNameMutation",
		"modifyEntitySchemaNameMutationInput",
		"modifyFulltextAnalyzerSchemaMutation",
		"modifyFulltextAnalyzerSchemaMutationInput",
		"modifyFulltextLanguageSchemaMutation",
		"modifyFulltextLanguageSchemaMutationInput",
		"modifyFulltextResourceSchemaMutation",
		"modifyFulltextResourceSchemaMutationInput",
		"modifyReferenceAttributeSchemaMutation",
		"modifyReferenceAttributeSchemaMutationInput",
		"modifyReferenceSchemaCardinalityMutation",
		"modifyReferenceSchemaCardinalityMutationInput",
		"modifyReferenceSchemaDeprecationNoticeMutation",
		"modifyReferenceSchemaDeprecationNoticeMutationInput",
		"modifyReferenceSchemaDescriptionMutation",
		"modifyReferenceSchemaDescriptionMutationInput",
		"modifyReferenceSchemaNameMutation",
		"modifyReferenceSchemaNameMutationInput",
		"modifyReferenceSchemaRelatedEntityGroupMutation",
		"modifyReferenceSchemaRelatedEntityGroupMutationInput",
		"modifyReferenceSchemaRelatedEntityMutation",
		"modifyReferenceSchemaRelatedEntityMutationInput",
		"modifyReferenceSortableAttributeCompoundSchemaMutation",
		"modifyReferenceSortableAttributeCompoundSchemaMutationInput",
		"modifyReflectedReferenceAttributeInheritanceSchemaMutation",
		"modifyReflectedReferenceAttributeInheritanceSchemaMutationInput",
		"modifySortableAttributeCompoundSchemaDeprecationNoticeMutation",
		"modifySortableAttributeCompoundSchemaDeprecationNoticeMutationInput",
		"modifySortableAttributeCompoundSchemaDescriptionMutation",
		"modifySortableAttributeCompoundSchemaDescriptionMutationInput",
		"modifySortableAttributeCompoundSchemaNameMutation",
		"modifySortableAttributeCompoundSchemaNameMutationInput",
		"mutation",
		"nameVariants",
		"object",
		"operation",
		"orderBehaviour",
		"orderDirection",
		"paginatedList",
		"price",
		"priceInnerRecordHandling",
		"query",
		"queryLabel",
		"queryPhase",
		"queryTelemetry",
		"queryTelemetryMetrics",
		"recordPage",
		"recordStrip",
		"reference",
		"referenceAttributeMutation",
		"referenceAttributeMutationInput",
		"referenceAttributeSchemaMutationInputAggregate",
		"referenceAttributeSchemaMutationUnion",
		"referenceIndexType",
		"referenceIndexedComponents",
		"referenceSchema",
		"referenceSearchMode",
		"referenceSortableAttributeCompoundSchemaMutationInputAggregate",
		"referenceSortableAttributeCompoundSchemaMutationUnion",
		"removeAssociatedDataMutation",
		"removeAssociatedDataMutationInput",
		"removeAssociatedDataSchemaMutation",
		"removeAssociatedDataSchemaMutationInput",
		"removeAttributeMutation",
		"removeAttributeMutationInput",
		"removeAttributeSchemaMutation",
		"removeAttributeSchemaMutationInput",
		"removeEntitySchemaMutation",
		"removeEntitySchemaMutationInput",
		"removeFulltextAnalyzerSchemaMutation",
		"removeFulltextAnalyzerSchemaMutationInput",
		"removeFulltextLanguageSchemaMutation",
		"removeFulltextLanguageSchemaMutationInput",
		"removeFulltextResourceSchemaMutation",
		"removeFulltextResourceSchemaMutationInput",
		"removeParentMutation",
		"removePriceMutation",
		"removePriceMutationInput",
		"removeReferenceGroupMutation",
		"removeReferenceGroupMutationInput",
		"removeReferenceMutation",
		"removeReferenceMutationInput",
		"removeReferenceSchemaMutation",
		"removeReferenceSchemaMutationInput",
		"removeSortableAttributeCompoundSchemaMutation",
		"removeSortableAttributeCompoundSchemaMutationInput",
		"scalar",
		"schemaSite",
		"scope",
		"scopedAttributeFilterAccelerators",
		"scopedAttributeUniquenessType",
		"scopedBucketedPartially",
		"scopedFacetedPartially",
		"scopedGlobalAttributeUniquenessType",
		"scopedHistogramIndexDefinition",
		"scopedReferenceIndexType",
		"scopedReferenceIndexedComponents",
		"scopedReferenceSearchMode",
		"setAssociatedDataSchemaConflictResolutionOverrideMutation",
		"setAssociatedDataSchemaConflictResolutionOverrideMutationInput",
		"setAssociatedDataSchemaLocalizedMutation",
		"setAssociatedDataSchemaLocalizedMutationInput",
		"setAssociatedDataSchemaNullableMutation",
		"setAssociatedDataSchemaNullableMutationInput",
		"setAssociatedDataSchemaSearchableMutation",
		"setAssociatedDataSchemaSearchableMutationInput",
		"setAttributeSchemaAcceleratedMutation",
		"setAttributeSchemaAcceleratedMutationInput",
		"setAttributeSchemaConflictResolutionOverrideMutation",
		"setAttributeSchemaConflictResolutionOverrideMutationInput",
		"setAttributeSchemaFilterableMutation",
		"setAttributeSchemaFilterableMutationInput",
		"setAttributeSchemaGloballyUniqueMutation",
		"setAttributeSchemaGloballyUniqueMutationInput",
		"setAttributeSchemaLocalizedMutation",
		"setAttributeSchemaLocalizedMutationInput",
		"setAttributeSchemaNormalizedMutation",
		"setAttributeSchemaNormalizedMutationInput",
		"setAttributeSchemaNullableMutation",
		"setAttributeSchemaNullableMutationInput",
		"setAttributeSchemaRepresentativeMutation",
		"setAttributeSchemaRepresentativeMutationInput",
		"setAttributeSchemaSearchableMutation",
		"setAttributeSchemaSearchableMutationInput",
		"setAttributeSchemaSortableMutation",
		"setAttributeSchemaSortableMutationInput",
		"setAttributeSchemaUniqueMutation",
		"setAttributeSchemaUniqueMutationInput",
		"setEntitySchemaWithGeneratedPrimaryKeyMutation",
		"setEntitySchemaWithGeneratedPrimaryKeyMutationInput",
		"setEntitySchemaWithHierarchyMutation",
		"setEntitySchemaWithHierarchyMutationInput",
		"setEntitySchemaWithPriceMutation",
		"setEntitySchemaWithPriceMutationInput",
		"setEntityScopeMutation",
		"setEntityScopeMutationInput",
		"setParentMutation",
		"setParentMutationInput",
		"setPriceInnerRecordHandlingMutation",
		"setPriceInnerRecordHandlingMutationInput",
		"setReferenceGroupMutation",
		"setReferenceGroupMutationInput",
		"setReferenceSchemaBucketedMutation",
		"setReferenceSchemaBucketedMutationInput",
		"setReferenceSchemaConflictResolutionOverrideMutation",
		"setReferenceSchemaConflictResolutionOverrideMutationInput",
		"setReferenceSchemaFacetedMutation",
		"setReferenceSchemaFacetedMutationInput",
		"setReferenceSchemaIndexedMutation",
		"setReferenceSchemaIndexedMutationInput",
		"setReferenceSchemaSearchableThroughMutation",
		"setReferenceSchemaSearchableThroughMutationInput",
		"setSortableAttributeCompoundIndexedMutationInput",
		"setSortableAttributeCompoundSchemaIndexedMutation",
		"sortableAttributeCompoundSchema",
		"string",
		"stripList",
		"subscription",
		"synonymGroup",
		"transactionMutation",
		"updateCatalogSchemaRequest",
		"updateEntitySchemaRequest",
		"upsertAssociatedDataMutation",
		"upsertAssociatedDataMutationInput",
		"upsertAttributeMutation",
		"upsertAttributeMutationInput",
		"upsertPriceMutation",
		"upsertPriceMutationInput",
		"useGlobalAttributeSchemaMutation",
		"useGlobalAttributeSchemaMutationInput",
		"uuid",
		// Types registered when a catalog has collections with matching data or features.
		"attributeSpecialValue",
		"bigDecimalNumberRange",
		"byte",
		"byteNumberRange",
		"catalogCurrency",
		"catalogLocale",
		"complexDataObject",
		"date",
		"emptyHierarchicalEntityBehaviour",
		"entityUnion",
		"expression",
		"facetGroupRelationLevel",
		"facetRelationType",
		"facetStatisticsDepth",
		"globalAttributes",
		"hierarchyParentsBehaviour",
		"integerNumberRange",
		"localDateTime",
		"localTime",
		"localizedEntityUnion",
		"longNumberRange",
		"offsetDateTime",
		"predecessor",
		"priceContentMode",
		"priceForSale",
		"queryHeaderArgumentsJoinType",
		"queryHeaderFilterArgumentsJoinType",
		"queryPriceMode",
		"referencePage",
		"referenceStrip",
		"referencedEntityPredecessor",
		"short",
		"shortNumberRange",
		"statisticsBase",
		"statisticsType",
		"traversalMode",
		// Text-matching telemetry objects and enums.
		"fulltextFieldKind",
		"fulltextTermExactness",
		"fulltextVariantOrigin",
		"textMatchingBudgetPass",
		"textMatchingBudgetStop",
		"textMatchingBudgetUnit",
		"textMatchingCapOutcome",
		"textMatchingEmptyReason",
		"textMatchingExplanation",
		"textMatchingFirstCut",
		"textMatchingLiftingWork",
		"textMatchingOmittedTerms",
		"textMatchingQueryWord",
		"textMatchingSearchGroup",
		"textMatchingSearchOutcome",
		"textMatchingSearchPlace",
		"textMatchingSearchPreparation",
		"textMatchingSkipReason",
		"textMatchingTermExpansion",
		"textMatchingTermFate",
		"textMatchingTermLift",
		"textMatchingTextSearch",
		"textMatchingVariantLane",
		"textMatchingWordInGroup",
		"textMatchingWordOutcome",
		"textMatchingWordPart",
		"textMatchingWordVariant",
		// Text-ranking telemetry objects and enums.
		"textRanking",
		"textRankingAttributePosition",
		"textRankingEntity",
		"textRankingOrdering",
		"textRankingOrderingStatus",
		"textRankingPlaceStrength",
		"textRankingPlaceTerm",
		"textRankingPolicyPlace",
		"textRankingSegment",
		"textRankingSourceStrength",
		"textRankingStep",
		"textRankingStepKind",
		"textRankingTextPolicy",
		"textRankingTextQuality",
		"textRankingTextRank",
		"textRankingTextStrength",
		"textRankingWeightOrigin",
		"textRankingWordMatch",

		// Entity explanation (JSON APIs)
		"entityExplanation",
		"entityExplanationCutTerm",
		"entityExplanationEntityState",
		"entityExplanationExcludingConstraint",
		"entityExplanationExplainedEntity",
		"entityExplanationLastOnPage",
		"entityExplanationNotTakenBy",
		"entityExplanationNotTakenReason",
		"entityExplanationOmittedTargets",
		"entityExplanationOrderingRank",
		"entityExplanationPlaceText",
		"entityExplanationSourceWord",
		"entityExplanationTextPlace",
		"entityExplanationTextScore",
		"entityExplanationTextSource",
		"entityExplanationTextSourceStatus",
		// Collection names whose generated suffix types would match the catalog types above.
		"associatedData",
		"attribute",
		"base",
		"entityAttribute",
		"fulltextAnalyzer",
		"fulltextLanguage",
		"fulltextResource",
		"global",
		"globalAttribute",
		"record",
		"sortableAttributeCompound"
	);
	/**
	 * Normalized version of {@link #RESERVED_KEYWORDS} that is case and separator insensitive. This is so that we
	 * don't have to compute it for every case for every checked classifier.
	 */
	private static final Map<ClassifierType, Set<Keyword>> NORMALIZED_RESERVED_KEYWORDS;
	/**
	 * Collection names reserved by the catalog APIs, each as its lower-case words joined without separators - the
	 * published PascalCase type name with its case folded.
	 */
	private static final Set<String> JOINED_RESERVED_COLLECTION_NAMES;
	/** Normalized prefixes and hexadecimal hashes of catalog API constraint container and wrapper types. */
	private static final Pattern RESERVED_CONSTRAINT_TYPE_NAME =
		Pattern.compile("(?:(?:head|filter|order|require)container|wrapperobject)[0-9a-f]{0,16}");
	/** Error reason shared by reserved classifier names and reserved catalog API type namespaces. */
	private static final String RESERVED_KEYWORD_REASON =
		"it is reserved keyword or can be converted into reserved keyword";
	private static final Pattern SUPPORTED_FORMAT_PATTERN = Pattern.compile("(^[\\p{Alpha}][\\p{Alnum}_.\\-~]{0,254}$)");

	static {
		NORMALIZED_RESERVED_KEYWORDS = RESERVED_KEYWORDS.entrySet()
			.stream()
			.map(entry -> Map.entry(
				entry.getKey(),
				entry.getValue()
					.stream()
					.map(ClassifierUtils::normalizeClassifier)
					.collect(Collectors.toUnmodifiableSet())
			))
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		JOINED_RESERVED_COLLECTION_NAMES = CATALOG_API_RESERVED_COLLECTION_NAMES.stream()
			.map(name -> String.join("", normalizeClassifier(name).words()))
			.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * Retrieves a map containing the normalized reserved keywords for each classifier type.
	 *
	 * @return a map where the key is a ClassifierType and the value is a set of normalized keywords associated with that classifier type.
	 */
	@Nonnull
	public static Map<ClassifierType, Set<Keyword>> getNormalizedReservedKeywords() {
		return NORMALIZED_RESERVED_KEYWORDS;
	}

	/**
	 * Validates format of passed classifier. Classifier is considered valid if is not empty, doesn't have leading or
	 * trailing whitespace and has valid case (valid cases are base case, camelCase, PascalCase, snake_case,
	 * UPPER_SNAKE_CASE and kebab-case).
	 *
	 * @param classifierType kind of classifier being validated
	 * @param classifier classifier to validate
	 * @throws InvalidClassifierFormatException if classifier is not valid according to above-mentioned rules
	 */
	public static void validateClassifierFormat(@Nonnull ClassifierType classifierType, @Nonnull String classifier) {
		validateClassifierFormat(
			classifierType, classifier, NORMALIZED_RESERVED_KEYWORDS.getOrDefault(classifierType, Set.of())
		);
	}

	/**
	 * Validates a collection name against the entity classifier rules and the catalog API type reservations.
	 *
	 * A collection publishes its name as a type of the catalog GraphQL and REST APIs, so only the points that name a
	 * collection - its creation and the destination of a rename - use this method. Reference target and group types
	 * keep {@link #validateClassifierFormat(ClassifierType, String)}. Catalog API type names are compared by their
	 * lower-case words joined without separators, which is the published PascalCase name with its case folded, so
	 * every case and separator spelling of a reserved type name is refused, and so is every name made of a hashed
	 * constraint container or wrapper prefix followed by up to 16 hexadecimal digits.
	 *
	 * @param name collection name to validate
	 * @throws InvalidClassifierFormatException if the name is malformed or reserved
	 */
	public static void validateCollectionName(@Nonnull String name) {
		final Keyword normalized = validateClassifierFormat(
			ClassifierType.ENTITY, name, NORMALIZED_RESERVED_KEYWORDS.get(ClassifierType.ENTITY)
		);
		// joined words equal the published type name with its case folded, so `u_u_i_d` meets the `UUID` scalar
		final String joined = String.join("", normalized.words());
		Assert.isTrue(
			!JOINED_RESERVED_COLLECTION_NAMES.contains(joined) &&
				!RESERVED_CONSTRAINT_TYPE_NAME.matcher(joined).matches(),
			() -> new InvalidClassifierFormatException(ClassifierType.ENTITY, name, RESERVED_KEYWORD_REASON)
		);
	}

	/**
	 * Applies the classifier format rules and checks the supplied set of reserved keywords.
	 *
	 * @param classifierType kind of classifier reported in validation errors
	 * @param classifier classifier to validate
	 * @param reservedKeywords normalized keywords reserved for this validation
	 * @return the normalized classifier
	 * @throws InvalidClassifierFormatException if the classifier is malformed or reserved
	 */
	@Nonnull
	private static Keyword validateClassifierFormat(
		@Nonnull ClassifierType classifierType,
		@Nonnull String classifier,
		@Nonnull Set<Keyword> reservedKeywords
	) {
		Assert.isTrue(
			!classifier.isBlank(),
			() -> new InvalidClassifierFormatException(classifierType, classifier, "it is empty")
		);
		Assert.isTrue(
			classifier.equals(classifier.strip()),
			() -> new InvalidClassifierFormatException(classifierType, classifier, "it contains leading or trailing whitespace")
		);
		final Keyword normalized = normalizeClassifier(classifier);
		Assert.isTrue(
			!reservedKeywords.contains(normalized),
			() -> new InvalidClassifierFormatException(classifierType, classifier, RESERVED_KEYWORD_REASON)
		);

		Assert.isTrue(
			SUPPORTED_FORMAT_PATTERN.matcher(classifier).matches(),
			() -> new InvalidClassifierFormatException(
				classifierType, classifier,
				"invalid name - only alphanumeric and these ASCII characters are allowed: _.-~"
			)
		);
		return normalized;
	}

	/**
	 * Splits a classifier into words and folds their case independently of the default locale.
	 *
	 * @param classifier name to normalize
	 * @return keyword for case- and separator-insensitive comparison
	 */
	@Nonnull
	private static Keyword normalizeClassifier(@Nonnull String classifier) {
		final LongHashFunction xx3 = LongHashFunction.xx3();
		final String[] words = StringUtils.splitStringWithCaseIntoWords(classifier)
			.stream()
			.map(word -> word.toLowerCase(Locale.ROOT))
			.toArray(String[]::new);
		final long hash = xx3.hashLongs(
			Arrays.stream(words)
				.mapToLong(xx3::hashChars)
				.toArray()
		);
		return new Keyword(hash, classifier, words);
	}

	/**
	 * The keyword represents an internal keyword split by camel-case containing the has for quick comparison.
	 */
	public record Keyword(
		long hash,
		@Nonnull String classifier,
		@Nonnull String[] words
	) {

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;

			Keyword keyword = (Keyword) o;

			if (this.hash != keyword.hash) return false;
			return Arrays.equals(this.words, keyword.words);
		}

		@Override
		public int hashCode() {
			return Long.hashCode(this.hash);
		}
	}

}
