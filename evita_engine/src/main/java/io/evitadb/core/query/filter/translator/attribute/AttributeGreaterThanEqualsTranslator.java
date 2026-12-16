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

package io.evitadb.core.query.filter.translator.attribute;

import io.evitadb.api.query.filter.AttributeGreaterThan;
import io.evitadb.api.query.filter.AttributeGreaterThanEquals;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.attribute.ThresholdOperator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.attribute.alternative.AttributeValueMatcher;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link AttributeGreaterThan} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class AttributeGreaterThanEqualsTranslator extends AbstractAttributeComparisonTranslator
	implements FilteringConstraintTranslator<AttributeGreaterThanEquals>,
	AttributeValueMatchingTranslator<AttributeGreaterThanEquals> {

	public AttributeGreaterThanEqualsTranslator() {
		super(
			ThresholdOperator.GREATER_THAN_EQUALS,
			FilterIndex::getRecordsGreaterThanEqFormula,
			"greater than or equals"
		);
	}

	@Nonnull
	@Override
	public Formula translate(@Nonnull AttributeGreaterThanEquals attributeGreaterThanEquals, @Nonnull FilterByVisitor filterByVisitor) {
		return translateInternal(attributeGreaterThanEquals, filterByVisitor, this);
	}

	@Nonnull
	@Override
	public AttributeValueMatcher createMatcher(
		@Nonnull AttributeGreaterThanEquals attributeGreaterThanEquals,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull AttributeIndexKey attributeIndexKey,
		@Nonnull UnaryOperator<String> stringNormalizer,
		@Nonnull Supplier<OffsetDateTime> now
	) {
		return createComparisonMatcher(attributeGreaterThanEquals, attributeSchema, attributeIndexKey,
			stringNormalizer);
	}

	@Nonnull
	@Override
	public Serializable[] getIndexProbeValues(@Nonnull AttributeGreaterThanEquals attributeGreaterThanEquals) {
		return new Serializable[]{attributeGreaterThanEquals.getAttributeValue()};
	}

}
