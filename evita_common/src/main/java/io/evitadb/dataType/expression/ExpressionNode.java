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

package io.evitadb.dataType.expression;

import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.NumberRange;
import io.evitadb.dataType.exception.InconvertibleDataTypeException;
import io.evitadb.dataType.exception.UnsupportedDataTypeException;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.ExpressionEvaluationException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Objects;

/**
 * Atomic data structure for {@link Expression} evaluation. It represents a single node (operator or operand) in
 * the expression tree.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public interface ExpressionNode extends Serializable {

	/**
	 * Converts an evaluated operand using the existing data type conversion rules.
	 *
	 * @param operand the evaluated operand
	 * @param targetType the type requested for the operation
	 * @return the converted operand
	 * @throws ExpressionEvaluationException if the conversion fails for the operand value
	 */
	@Nullable
	static <T extends Serializable> T convertOperand(@Nonnull Serializable operand, @Nonnull Class<T> targetType) {
		try {
			return EvitaDataTypes.toTargetType(operand, targetType);
		} catch (InconvertibleDataTypeException | NumberFormatException | ArithmeticException e) {
			throw new ExpressionEvaluationException(
				"Cannot convert expression operand to " + targetType.getSimpleName() + ": " + e.getMessage(),
				"The expression operand cannot be converted to " + targetType.getSimpleName() + ".",
				e
			);
		} catch (EvitaInvalidUsageException e) {
			// The range validators and the converter's target-type assertion throw the same plain exception.
			final StackTraceElement[] trace = e.getStackTrace();
			if (e.getClass() == EvitaInvalidUsageException.class && trace.length > 0) {
				final String origin = trace[0].getClassName();
				if (DateTimeRange.class.getName().equals(origin) || NumberRange.class.getName().equals(origin)) {
					throw new ExpressionEvaluationException(
						"Cannot convert expression operand to " + targetType.getSimpleName() + ": " + e.getMessage(),
						e.getPublicMessage(),
						e
					);
				}
			}
			throw e;
		}
	}

	/**
	 * Returns children of this node. If the node doesn't support children, returns null.
	 */
	@Nullable
	ExpressionNode[] getChildren();

	/**
	 * Computes the result of evaluating this expression node within the given context.
	 *
	 * @param context the context in which the predicate is evaluated
	 * @return the result of the computation as a Serializable object
	 * @throws ExpressionEvaluationException if an error occurs during the evaluation of the expression
	 */
	@Nullable
	Serializable compute(@Nonnull ExpressionEvaluationContext context) throws ExpressionEvaluationException;

	/**
	 * Computes the result of evaluating this expression node within the given context and converts it to the specified
	 * class type.
	 *
	 * @param context the context in which the predicate is evaluated
	 * @param clazz the class to which the result should be converted
	 * @return the result of the computation as an object of the specified class
	 * @throws ExpressionEvaluationException if an error occurs during the evaluation of the expression
	 */
	@Nullable
	default <T extends Serializable> T compute(@Nonnull ExpressionEvaluationContext context, @Nonnull Class<T> clazz) throws ExpressionEvaluationException {
		final Serializable computed = compute(context);
		if (computed == null) {
			return null;
		}
		return Objects.requireNonNull(convertOperand(computed, clazz));
	}

	/**
	 * Determines the possible numeric range of values for this expression node. In other words tries to identify
	 * the minimum and maximum values that the expression can evaluate to (if it's possible to determine them).
	 * This method can be used to limit the range of tested variable values in order to optimize the evaluation
	 * of the expression.
	 *
	 * @return a BigDecimalNumberRange representing the possible range of values
	 * @throws UnsupportedDataTypeException if the data type is not supported
	 */
	@Nonnull
	BigDecimalNumberRange determinePossibleRange() throws UnsupportedDataTypeException;

	/**
	 * Accepts a node visitor.
	 */
	void accept(@Nonnull ExpressionNodeVisitor visitor);

}