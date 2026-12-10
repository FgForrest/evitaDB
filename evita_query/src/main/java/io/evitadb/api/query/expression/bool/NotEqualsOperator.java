/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

package io.evitadb.api.query.expression.bool;


import io.evitadb.api.query.expression.AbstractBinaryOperator;
import io.evitadb.api.query.expression.ExpressionPrecedence;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.exception.UnsupportedDataTypeException;
import io.evitadb.dataType.expression.ExpressionEvaluationContext;
import io.evitadb.dataType.expression.ExpressionNode;
import io.evitadb.exception.ExpressionEvaluationException;
import io.evitadb.utils.Assert;
import lombok.EqualsAndHashCode;

import javax.annotation.Nonnull;
import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * The NotEqualsOperator class implements the ExpressionNode interface and is used to compare two operands for equality and
 * negate the result.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@EqualsAndHashCode(callSuper = true)
public class NotEqualsOperator extends AbstractBinaryOperator implements BooleanOperator {
	@Serial private static final long serialVersionUID = -3906474600354280068L;

	public NotEqualsOperator(@Nonnull ExpressionNode leftOperator, @Nonnull ExpressionNode rightOperator) {
		super(leftOperator, rightOperator);
	}

	@Nonnull
	@Override
	protected String getOperatorSymbol() {
		return "!=";
	}

	@Override
	protected int getPrecedence() {
		return ExpressionPrecedence.EQUALITY;
	}

	@Nonnull
	@Override
	public Boolean compute(@Nonnull ExpressionEvaluationContext context) {
		final Serializable value1 = getLeftOperand().compute(context);
		final Serializable value2 = getRightOperand().compute(context);
		if (value1 == null && value2 == null) {
			return false;
		}
		if ((value1 == null) != (value2 == null)) {
			return true;
		}

		Assert.isTrue(
			value1 instanceof Comparable,
			() -> new ExpressionEvaluationException(
				"Not equals function left operand must be comparable!",
				"Not equals function operand must be comparable!"
			)
		);
		Assert.isTrue(
			value2 instanceof Comparable,
			() -> new ExpressionEvaluationException(
				"Not equals function right operand must be comparable!",
				"Not equals function operand must be comparable!"
			)
		);
		final Serializable convertedValue2 =
			Objects.requireNonNull(ExpressionNode.convertOperand(value2, value1.getClass()));

		//noinspection rawtypes,unchecked
		return ((Comparable) value1).compareTo(convertedValue2) != 0;
	}

	@Nonnull
	@Override
	public BigDecimalNumberRange determinePossibleRange() throws UnsupportedDataTypeException {
		return BigDecimalNumberRange.INFINITE;
	}
}
