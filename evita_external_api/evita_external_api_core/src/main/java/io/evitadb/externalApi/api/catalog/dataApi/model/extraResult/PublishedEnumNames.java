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

package io.evitadb.externalApi.api.catalog.dataApi.model.extraResult;

import io.evitadb.api.requestResponse.extraResult.EntityExplanation.EntityState;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.NotTakenReason;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.TextSourceStatus;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.StepKind;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;

import javax.annotation.Nonnull;
import java.util.Map;

/**
 * Resolves the shared schema name of a Java enum. Explicit names distinguish enums from object types that use
 * collection names in the same schema.
 */
public final class PublishedEnumNames {

	/** Explicit schema names declared alongside the descriptors that publish the enums. */
	private static final Map<Class<? extends Enum<?>>, String> PUBLISHED_ENUM_NAMES = Map.ofEntries(
		Map.entry(SearchOutcome.class, "TextMatchingSearchOutcome"),
		Map.entry(EmptyReason.class, "TextMatchingEmptyReason"),
		Map.entry(SkipReason.class, "TextMatchingSkipReason"),
		Map.entry(WordOutcome.class, "TextMatchingWordOutcome"),
		Map.entry(VariantLane.class, "TextMatchingVariantLane"),
		Map.entry(TermFate.class, "TextMatchingTermFate"),
		Map.entry(BudgetUnit.class, "TextMatchingBudgetUnit"),
		Map.entry(BudgetStop.class, "TextMatchingBudgetStop"),
		Map.entry(OrderingStatus.class, "TextRankingOrderingStatus"),
		Map.entry(StepKind.class, "TextRankingStepKind"),
		Map.entry(WeightOrigin.class, "TextRankingWeightOrigin"),
		Map.entry(NotTakenReason.class, "EntityExplanationNotTakenReason"),
		Map.entry(EntityState.class, "EntityExplanationEntityState"),
		Map.entry(TextSourceStatus.class, "EntityExplanationTextSourceStatus")
	);

	/** Prevents instantiation of the enum naming utility. */
	private PublishedEnumNames() {
	}

	/**
	 * Gets the name used when referencing and registering the given enum in an external schema.
	 *
	 * @param enumType Java enum whose constants the schema exposes
	 * @return the explicit published name when configured, otherwise the Java simple name
	 */
	@Nonnull
	public static String publishedEnumName(@Nonnull Class<?> enumType) {
		return PUBLISHED_ENUM_NAMES.getOrDefault(enumType, enumType.getSimpleName());
	}
}
