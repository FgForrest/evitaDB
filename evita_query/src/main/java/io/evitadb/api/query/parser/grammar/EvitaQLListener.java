/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023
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

// Generated from EvitaQL.g4 by ANTLR 4.13.2

package io.evitadb.api.query.parser.grammar;

import org.antlr.v4.runtime.tree.ParseTreeListener;

/**
 * This interface defines a complete listener for a parse tree produced by
 * {@link EvitaQLParser}.
 */
public interface EvitaQLListener extends ParseTreeListener {
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#queryUnit}.
	 * @param ctx the parse tree
	 */
	void enterQueryUnit(EvitaQLParser.QueryUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#queryUnit}.
	 * @param ctx the parse tree
	 */
	void exitQueryUnit(EvitaQLParser.QueryUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#headConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void enterHeadConstraintListUnit(EvitaQLParser.HeadConstraintListUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#headConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void exitHeadConstraintListUnit(EvitaQLParser.HeadConstraintListUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#filterConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void enterFilterConstraintListUnit(EvitaQLParser.FilterConstraintListUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#filterConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void exitFilterConstraintListUnit(EvitaQLParser.FilterConstraintListUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#orderConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void enterOrderConstraintListUnit(EvitaQLParser.OrderConstraintListUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#orderConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void exitOrderConstraintListUnit(EvitaQLParser.OrderConstraintListUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#requireConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void enterRequireConstraintListUnit(EvitaQLParser.RequireConstraintListUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#requireConstraintListUnit}.
	 * @param ctx the parse tree
	 */
	void exitRequireConstraintListUnit(EvitaQLParser.RequireConstraintListUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#valueTokenUnit}.
	 * @param ctx the parse tree
	 */
	void enterValueTokenUnit(EvitaQLParser.ValueTokenUnitContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#valueTokenUnit}.
	 * @param ctx the parse tree
	 */
	void exitValueTokenUnit(EvitaQLParser.ValueTokenUnitContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#query}.
	 * @param ctx the parse tree
	 */
	void enterQuery(EvitaQLParser.QueryContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#query}.
	 * @param ctx the parse tree
	 */
	void exitQuery(EvitaQLParser.QueryContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#constraint}.
	 * @param ctx the parse tree
	 */
	void enterConstraint(EvitaQLParser.ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#constraint}.
	 * @param ctx the parse tree
	 */
	void exitConstraint(EvitaQLParser.ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code headContainerConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHeadContainerConstraint(EvitaQLParser.HeadContainerConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code headContainerConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHeadContainerConstraint(EvitaQLParser.HeadContainerConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code collectionConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void enterCollectionConstraint(EvitaQLParser.CollectionConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code collectionConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void exitCollectionConstraint(EvitaQLParser.CollectionConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code labelConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void enterLabelConstraint(EvitaQLParser.LabelConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code labelConstraint}
	 * labeled alternative in {@link EvitaQLParser#headConstraint}.
	 * @param ctx the parse tree
	 */
	void exitLabelConstraint(EvitaQLParser.LabelConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code filterByConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFilterByConstraint(EvitaQLParser.FilterByConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code filterByConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFilterByConstraint(EvitaQLParser.FilterByConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code filterGroupByConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFilterGroupByConstraint(EvitaQLParser.FilterGroupByConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code filterGroupByConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFilterGroupByConstraint(EvitaQLParser.FilterGroupByConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code andConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAndConstraint(EvitaQLParser.AndConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code andConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAndConstraint(EvitaQLParser.AndConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code orConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterOrConstraint(EvitaQLParser.OrConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code orConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitOrConstraint(EvitaQLParser.OrConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code notConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterNotConstraint(EvitaQLParser.NotConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code notConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitNotConstraint(EvitaQLParser.NotConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code userFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterUserFilterConstraint(EvitaQLParser.UserFilterConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code userFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitUserFilterConstraint(EvitaQLParser.UserFilterConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeEqualsConstraint(EvitaQLParser.AttributeEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeEqualsConstraint(EvitaQLParser.AttributeEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeGreaterThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeGreaterThanConstraint(EvitaQLParser.AttributeGreaterThanConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeGreaterThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeGreaterThanConstraint(EvitaQLParser.AttributeGreaterThanConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeGreaterThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeGreaterThanEqualsConstraint(EvitaQLParser.AttributeGreaterThanEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeGreaterThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeGreaterThanEqualsConstraint(EvitaQLParser.AttributeGreaterThanEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeLessThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeLessThanConstraint(EvitaQLParser.AttributeLessThanConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeLessThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeLessThanConstraint(EvitaQLParser.AttributeLessThanConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeLessThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeLessThanEqualsConstraint(EvitaQLParser.AttributeLessThanEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeLessThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeLessThanEqualsConstraint(EvitaQLParser.AttributeLessThanEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeBetweenConstraint(EvitaQLParser.AttributeBetweenConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeBetweenConstraint(EvitaQLParser.AttributeBetweenConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeInSetConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeInSetConstraint(EvitaQLParser.AttributeInSetConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeInSetConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeInSetConstraint(EvitaQLParser.AttributeInSetConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeContainsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeContainsConstraint(EvitaQLParser.AttributeContainsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeContainsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeContainsConstraint(EvitaQLParser.AttributeContainsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeStartsWithConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeStartsWithConstraint(EvitaQLParser.AttributeStartsWithConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeStartsWithConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeStartsWithConstraint(EvitaQLParser.AttributeStartsWithConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeEndsWithConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeEndsWithConstraint(EvitaQLParser.AttributeEndsWithConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeEndsWithConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeEndsWithConstraint(EvitaQLParser.AttributeEndsWithConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeEqualsTrueConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeEqualsTrueConstraint(EvitaQLParser.AttributeEqualsTrueConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeEqualsTrueConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeEqualsTrueConstraint(EvitaQLParser.AttributeEqualsTrueConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeEqualsFalseConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeEqualsFalseConstraint(EvitaQLParser.AttributeEqualsFalseConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeEqualsFalseConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeEqualsFalseConstraint(EvitaQLParser.AttributeEqualsFalseConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeIsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeIsConstraint(EvitaQLParser.AttributeIsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeIsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeIsConstraint(EvitaQLParser.AttributeIsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeIsNullConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeIsNullConstraint(EvitaQLParser.AttributeIsNullConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeIsNullConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeIsNullConstraint(EvitaQLParser.AttributeIsNullConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeIsNotNullConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeIsNotNullConstraint(EvitaQLParser.AttributeIsNotNullConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeIsNotNullConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeIsNotNullConstraint(EvitaQLParser.AttributeIsNotNullConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeInRangeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeInRangeConstraint(EvitaQLParser.AttributeInRangeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeInRangeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeInRangeConstraint(EvitaQLParser.AttributeInRangeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeInRangeNowConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeInRangeNowConstraint(EvitaQLParser.AttributeInRangeNowConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeInRangeNowConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeInRangeNowConstraint(EvitaQLParser.AttributeInRangeNowConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyInSetConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyInSetConstraint(EvitaQLParser.EntityPrimaryKeyInSetConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyInSetConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyInSetConstraint(EvitaQLParser.EntityPrimaryKeyInSetConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyGreaterThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyGreaterThanConstraint(EvitaQLParser.EntityPrimaryKeyGreaterThanConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyGreaterThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyGreaterThanConstraint(EvitaQLParser.EntityPrimaryKeyGreaterThanConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyGreaterThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyGreaterThanEqualsConstraint(EvitaQLParser.EntityPrimaryKeyGreaterThanEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyGreaterThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyGreaterThanEqualsConstraint(EvitaQLParser.EntityPrimaryKeyGreaterThanEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyLessThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyLessThanConstraint(EvitaQLParser.EntityPrimaryKeyLessThanConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyLessThanConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyLessThanConstraint(EvitaQLParser.EntityPrimaryKeyLessThanConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyLessThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyLessThanEqualsConstraint(EvitaQLParser.EntityPrimaryKeyLessThanEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyLessThanEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyLessThanEqualsConstraint(EvitaQLParser.EntityPrimaryKeyLessThanEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyBetweenConstraint(EvitaQLParser.EntityPrimaryKeyBetweenConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyBetweenConstraint(EvitaQLParser.EntityPrimaryKeyBetweenConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityLocaleEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityLocaleEqualsConstraint(EvitaQLParser.EntityLocaleEqualsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityLocaleEqualsConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityLocaleEqualsConstraint(EvitaQLParser.EntityLocaleEqualsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceInCurrencyConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceInCurrencyConstraint(EvitaQLParser.PriceInCurrencyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceInCurrencyConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceInCurrencyConstraint(EvitaQLParser.PriceInCurrencyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceInPriceListsConstraints}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceInPriceListsConstraints(EvitaQLParser.PriceInPriceListsConstraintsContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceInPriceListsConstraints}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceInPriceListsConstraints(EvitaQLParser.PriceInPriceListsConstraintsContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceValidInNowConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceValidInNowConstraint(EvitaQLParser.PriceValidInNowConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceValidInNowConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceValidInNowConstraint(EvitaQLParser.PriceValidInNowConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceValidInConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceValidInConstraint(EvitaQLParser.PriceValidInConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceValidInConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceValidInConstraint(EvitaQLParser.PriceValidInConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceBetweenConstraint(EvitaQLParser.PriceBetweenConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceBetweenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceBetweenConstraint(EvitaQLParser.PriceBetweenConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetHavingConstraint(EvitaQLParser.FacetHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetHavingConstraint(EvitaQLParser.FacetHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code histogramHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHistogramHavingConstraint(EvitaQLParser.HistogramHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code histogramHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHistogramHavingConstraint(EvitaQLParser.HistogramHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetIncludingChildrenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetIncludingChildrenConstraint(EvitaQLParser.FacetIncludingChildrenConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetIncludingChildrenConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetIncludingChildrenConstraint(EvitaQLParser.FacetIncludingChildrenConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetIncludingChildrenHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetIncludingChildrenHavingConstraint(EvitaQLParser.FacetIncludingChildrenHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetIncludingChildrenHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetIncludingChildrenHavingConstraint(EvitaQLParser.FacetIncludingChildrenHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetIncludingChildrenExceptConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetIncludingChildrenExceptConstraint(EvitaQLParser.FacetIncludingChildrenExceptConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetIncludingChildrenExceptConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetIncludingChildrenExceptConstraint(EvitaQLParser.FacetIncludingChildrenExceptConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceHavingConstraint(EvitaQLParser.ReferenceHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceHavingConstraint(EvitaQLParser.ReferenceHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyWithinConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinConstraint(EvitaQLParser.HierarchyWithinConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyWithinConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinConstraint(EvitaQLParser.HierarchyWithinConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyWithinSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinSelfConstraint(EvitaQLParser.HierarchyWithinSelfConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyWithinSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinSelfConstraint(EvitaQLParser.HierarchyWithinSelfConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyWithinRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinRootConstraint(EvitaQLParser.HierarchyWithinRootConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyWithinRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinRootConstraint(EvitaQLParser.HierarchyWithinRootConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyWithinRootSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinRootSelfConstraint(EvitaQLParser.HierarchyWithinRootSelfConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyWithinRootSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinRootSelfConstraint(EvitaQLParser.HierarchyWithinRootSelfConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyDirectRelationConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyDirectRelationConstraint(EvitaQLParser.HierarchyDirectRelationConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyDirectRelationConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyDirectRelationConstraint(EvitaQLParser.HierarchyDirectRelationConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyHavingConstraint(EvitaQLParser.HierarchyHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyHavingConstraint(EvitaQLParser.HierarchyHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyAnyHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyAnyHavingConstraint(EvitaQLParser.HierarchyAnyHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyAnyHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyAnyHavingConstraint(EvitaQLParser.HierarchyAnyHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyExcludingRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyExcludingRootConstraint(EvitaQLParser.HierarchyExcludingRootConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyExcludingRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyExcludingRootConstraint(EvitaQLParser.HierarchyExcludingRootConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyExcludingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyExcludingConstraint(EvitaQLParser.HierarchyExcludingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyExcludingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyExcludingConstraint(EvitaQLParser.HierarchyExcludingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityHavingConstraint(EvitaQLParser.EntityHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityHavingConstraint(EvitaQLParser.EntityHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code groupHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterGroupHavingConstraint(EvitaQLParser.GroupHavingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code groupHavingConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitGroupHavingConstraint(EvitaQLParser.GroupHavingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code filterInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFilterInScopeConstraint(EvitaQLParser.FilterInScopeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code filterInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFilterInScopeConstraint(EvitaQLParser.FilterInScopeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityScopeConstraint(EvitaQLParser.EntityScopeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityScopeConstraint(EvitaQLParser.EntityScopeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code textMatchesConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterTextMatchesConstraint(EvitaQLParser.TextMatchesConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code textMatchesConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitTextMatchesConstraint(EvitaQLParser.TextMatchesConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inAttributeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInAttributeConstraint(EvitaQLParser.InAttributeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inAttributeConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInAttributeConstraint(EvitaQLParser.InAttributeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inAttributeAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInAttributeAllConstraint(EvitaQLParser.InAttributeAllConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inAttributeAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInAttributeAllConstraint(EvitaQLParser.InAttributeAllConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inAssociatedDataConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInAssociatedDataConstraint(EvitaQLParser.InAssociatedDataConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inAssociatedDataConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInAssociatedDataConstraint(EvitaQLParser.InAssociatedDataConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inAssociatedDataAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInAssociatedDataAllConstraint(EvitaQLParser.InAssociatedDataAllConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inAssociatedDataAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInAssociatedDataAllConstraint(EvitaQLParser.InAssociatedDataAllConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInReferenceConstraint(EvitaQLParser.InReferenceConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInReferenceConstraint(EvitaQLParser.InReferenceConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code inEntityConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void enterInEntityConstraint(EvitaQLParser.InEntityConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code inEntityConstraint}
	 * labeled alternative in {@link EvitaQLParser#filterConstraint}.
	 * @param ctx the parse tree
	 */
	void exitInEntityConstraint(EvitaQLParser.InEntityConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code orderByConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterOrderByConstraint(EvitaQLParser.OrderByConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code orderByConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitOrderByConstraint(EvitaQLParser.OrderByConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code orderGroupByConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterOrderGroupByConstraint(EvitaQLParser.OrderGroupByConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code orderGroupByConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitOrderGroupByConstraint(EvitaQLParser.OrderGroupByConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeNaturalConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeNaturalConstraint(EvitaQLParser.AttributeNaturalConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeNaturalConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeNaturalConstraint(EvitaQLParser.AttributeNaturalConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeSetExactConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeSetExactConstraint(EvitaQLParser.AttributeSetExactConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeSetExactConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeSetExactConstraint(EvitaQLParser.AttributeSetExactConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeSetInFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeSetInFilterConstraint(EvitaQLParser.AttributeSetInFilterConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeSetInFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeSetInFilterConstraint(EvitaQLParser.AttributeSetInFilterConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceNaturalConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceNaturalConstraint(EvitaQLParser.PriceNaturalConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceNaturalConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceNaturalConstraint(EvitaQLParser.PriceNaturalConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceDiscountConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceDiscountConstraint(EvitaQLParser.PriceDiscountConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceDiscountConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceDiscountConstraint(EvitaQLParser.PriceDiscountConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code randomConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterRandomConstraint(EvitaQLParser.RandomConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code randomConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitRandomConstraint(EvitaQLParser.RandomConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code randomWithSeedConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterRandomWithSeedConstraint(EvitaQLParser.RandomWithSeedConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code randomWithSeedConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitRandomWithSeedConstraint(EvitaQLParser.RandomWithSeedConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referencePropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferencePropertyConstraint(EvitaQLParser.ReferencePropertyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referencePropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferencePropertyConstraint(EvitaQLParser.ReferencePropertyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code traverseByEntityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterTraverseByEntityPropertyConstraint(EvitaQLParser.TraverseByEntityPropertyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code traverseByEntityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitTraverseByEntityPropertyConstraint(EvitaQLParser.TraverseByEntityPropertyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code pickFirstByByEntityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPickFirstByByEntityPropertyConstraint(EvitaQLParser.PickFirstByByEntityPropertyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code pickFirstByByEntityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPickFirstByByEntityPropertyConstraint(EvitaQLParser.PickFirstByByEntityPropertyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyExactNatural}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyExactNatural(EvitaQLParser.EntityPrimaryKeyExactNaturalContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyExactNatural}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyExactNatural(EvitaQLParser.EntityPrimaryKeyExactNaturalContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyExactConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyExactConstraint(EvitaQLParser.EntityPrimaryKeyExactConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyExactConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyExactConstraint(EvitaQLParser.EntityPrimaryKeyExactConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPrimaryKeyInFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPrimaryKeyInFilterConstraint(EvitaQLParser.EntityPrimaryKeyInFilterConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPrimaryKeyInFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPrimaryKeyInFilterConstraint(EvitaQLParser.EntityPrimaryKeyInFilterConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityPropertyConstraint(EvitaQLParser.EntityPropertyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityPropertyConstraint(EvitaQLParser.EntityPropertyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityGroupPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityGroupPropertyConstraint(EvitaQLParser.EntityGroupPropertyConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityGroupPropertyConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityGroupPropertyConstraint(EvitaQLParser.EntityGroupPropertyConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code segmentsConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSegmentsConstraint(EvitaQLParser.SegmentsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code segmentsConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSegmentsConstraint(EvitaQLParser.SegmentsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code segmentConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSegmentConstraint(EvitaQLParser.SegmentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code segmentConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSegmentConstraint(EvitaQLParser.SegmentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code segmentLimitConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSegmentLimitConstraint(EvitaQLParser.SegmentLimitConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code segmentLimitConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSegmentLimitConstraint(EvitaQLParser.SegmentLimitConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code orderInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterOrderInScopeConstraint(EvitaQLParser.OrderInScopeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code orderInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitOrderInScopeConstraint(EvitaQLParser.OrderInScopeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code relevanceTextConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterRelevanceTextConstraint(EvitaQLParser.RelevanceTextConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code relevanceTextConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitRelevanceTextConstraint(EvitaQLParser.RelevanceTextConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeWeightConstraint(EvitaQLParser.AttributeWeightConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeWeightConstraint(EvitaQLParser.AttributeWeightConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code associatedDataWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAssociatedDataWeightConstraint(EvitaQLParser.AssociatedDataWeightConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code associatedDataWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAssociatedDataWeightConstraint(EvitaQLParser.AssociatedDataWeightConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceWeightConstraint(EvitaQLParser.ReferenceWeightConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceWeightConstraint(EvitaQLParser.ReferenceWeightConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityWeightConstraint(EvitaQLParser.EntityWeightConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityWeightConstraint}
	 * labeled alternative in {@link EvitaQLParser#orderConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityWeightConstraint(EvitaQLParser.EntityWeightConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code requireContainerConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterRequireContainerConstraint(EvitaQLParser.RequireContainerConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code requireContainerConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitRequireContainerConstraint(EvitaQLParser.RequireContainerConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code pageConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPageConstraint(EvitaQLParser.PageConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code pageConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPageConstraint(EvitaQLParser.PageConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code stripConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterStripConstraint(EvitaQLParser.StripConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code stripConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitStripConstraint(EvitaQLParser.StripConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityFetchConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityFetchConstraint(EvitaQLParser.EntityFetchConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityFetchConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityFetchConstraint(EvitaQLParser.EntityFetchConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code entityGroupFetchConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEntityGroupFetchConstraint(EvitaQLParser.EntityGroupFetchConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code entityGroupFetchConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEntityGroupFetchConstraint(EvitaQLParser.EntityGroupFetchConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeContentConstraint(EvitaQLParser.AttributeContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeContentConstraint(EvitaQLParser.AttributeContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceContentConstraint(EvitaQLParser.PriceContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceContentConstraint(EvitaQLParser.PriceContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceContentAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceContentAllConstraint(EvitaQLParser.PriceContentAllConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceContentAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceContentAllConstraint(EvitaQLParser.PriceContentAllConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceContentRespectingFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceContentRespectingFilterConstraint(EvitaQLParser.PriceContentRespectingFilterConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceContentRespectingFilterConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceContentRespectingFilterConstraint(EvitaQLParser.PriceContentRespectingFilterConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code associatedDataContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAssociatedDataContentConstraint(EvitaQLParser.AssociatedDataContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code associatedDataContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAssociatedDataContentConstraint(EvitaQLParser.AssociatedDataContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code allRefsReferenceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsReferenceContentConstraint(EvitaQLParser.AllRefsReferenceContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code allRefsReferenceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsReferenceContentConstraint(EvitaQLParser.AllRefsReferenceContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code multipleRefsReferenceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterMultipleRefsReferenceContentConstraint(EvitaQLParser.MultipleRefsReferenceContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code multipleRefsReferenceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitMultipleRefsReferenceContentConstraint(EvitaQLParser.MultipleRefsReferenceContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent1Constraint(EvitaQLParser.SingleRefReferenceContent1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent1Constraint(EvitaQLParser.SingleRefReferenceContent1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent2Constraint(EvitaQLParser.SingleRefReferenceContent2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent2Constraint(EvitaQLParser.SingleRefReferenceContent2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent3Constraint(EvitaQLParser.SingleRefReferenceContent3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent3Constraint(EvitaQLParser.SingleRefReferenceContent3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent4Constraint(EvitaQLParser.SingleRefReferenceContent4ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent4Constraint(EvitaQLParser.SingleRefReferenceContent4ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent5Constraint(EvitaQLParser.SingleRefReferenceContent5ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent5Constraint(EvitaQLParser.SingleRefReferenceContent5ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent6Constraint(EvitaQLParser.SingleRefReferenceContent6ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent6Constraint(EvitaQLParser.SingleRefReferenceContent6ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent7Constraint(EvitaQLParser.SingleRefReferenceContent7ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent7Constraint(EvitaQLParser.SingleRefReferenceContent7ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContent8Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent8Constraint(EvitaQLParser.SingleRefReferenceContent8ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContent8Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent8Constraint(EvitaQLParser.SingleRefReferenceContent8ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code allRefsWithAttributesReferenceContent1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent1Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code allRefsWithAttributesReferenceContent1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent1Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code allRefsWithAttributesReferenceContent2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent2Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code allRefsWithAttributesReferenceContent2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent2Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code allRefsWithAttributesReferenceContent3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent3Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code allRefsWithAttributesReferenceContent3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent3Constraint(EvitaQLParser.AllRefsWithAttributesReferenceContent3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes1Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes1Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes0Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes0Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes0ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes0Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes0Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes0ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes2Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes2Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes3Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes3Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes4Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes4ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes4Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes4ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes5Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes5ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes5Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes5ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes6Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes6ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes6Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes6ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes7Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes7ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes7Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes7ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes8Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes8Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes8ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes8Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes8Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes8ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes9Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes9Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes9ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes9Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes9Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes9ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes10Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes10Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes10ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes10Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes10Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes10ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes11Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes11Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes11ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes11Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes11Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes11ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRefReferenceContentWithAttributes12Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes12Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes12ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRefReferenceContentWithAttributes12Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes12Constraint(EvitaQLParser.SingleRefReferenceContentWithAttributes12ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code emptyHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEmptyHierarchyContentConstraint(EvitaQLParser.EmptyHierarchyContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code emptyHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEmptyHierarchyContentConstraint(EvitaQLParser.EmptyHierarchyContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code singleRequireHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSingleRequireHierarchyContentConstraint(EvitaQLParser.SingleRequireHierarchyContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code singleRequireHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSingleRequireHierarchyContentConstraint(EvitaQLParser.SingleRequireHierarchyContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code allRequiresHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAllRequiresHierarchyContentConstraint(EvitaQLParser.AllRequiresHierarchyContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code allRequiresHierarchyContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAllRequiresHierarchyContentConstraint(EvitaQLParser.AllRequiresHierarchyContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code defaultAccompanyingPriceListsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterDefaultAccompanyingPriceListsConstraint(EvitaQLParser.DefaultAccompanyingPriceListsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code defaultAccompanyingPriceListsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitDefaultAccompanyingPriceListsConstraint(EvitaQLParser.DefaultAccompanyingPriceListsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code accompanyingPriceContentDefaultConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAccompanyingPriceContentDefaultConstraint(EvitaQLParser.AccompanyingPriceContentDefaultConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code accompanyingPriceContentDefaultConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAccompanyingPriceContentDefaultConstraint(EvitaQLParser.AccompanyingPriceContentDefaultConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code accompanyingPriceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAccompanyingPriceContentConstraint(EvitaQLParser.AccompanyingPriceContentConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code accompanyingPriceContentConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAccompanyingPriceContentConstraint(EvitaQLParser.AccompanyingPriceContentConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceTypeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceTypeConstraint(EvitaQLParser.PriceTypeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceTypeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceTypeConstraint(EvitaQLParser.PriceTypeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code dataInLocalesAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterDataInLocalesAllConstraint(EvitaQLParser.DataInLocalesAllConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code dataInLocalesAllConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitDataInLocalesAllConstraint(EvitaQLParser.DataInLocalesAllConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code dataInLocalesConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterDataInLocalesConstraint(EvitaQLParser.DataInLocalesConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code dataInLocalesConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitDataInLocalesConstraint(EvitaQLParser.DataInLocalesConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary1Constraint(EvitaQLParser.FacetSummary1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary1Constraint(EvitaQLParser.FacetSummary1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary2Constraint(EvitaQLParser.FacetSummary2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary2Constraint(EvitaQLParser.FacetSummary2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary3Constraint(EvitaQLParser.FacetSummary3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary3Constraint(EvitaQLParser.FacetSummary3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary4Constraint(EvitaQLParser.FacetSummary4ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary4Constraint(EvitaQLParser.FacetSummary4ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary5Constraint(EvitaQLParser.FacetSummary5ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary5Constraint(EvitaQLParser.FacetSummary5ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary6Constraint(EvitaQLParser.FacetSummary6ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary6Constraint(EvitaQLParser.FacetSummary6ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummary7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary7Constraint(EvitaQLParser.FacetSummary7ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummary7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary7Constraint(EvitaQLParser.FacetSummary7ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummaryOfReference1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryOfReference1Constraint(EvitaQLParser.FacetSummaryOfReference1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummaryOfReference1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryOfReference1Constraint(EvitaQLParser.FacetSummaryOfReference1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetSummaryOfReference2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryOfReference2Constraint(EvitaQLParser.FacetSummaryOfReference2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetSummaryOfReference2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryOfReference2Constraint(EvitaQLParser.FacetSummaryOfReference2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary1Constraint(EvitaQLParser.ReferenceSummary1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary1Constraint(EvitaQLParser.ReferenceSummary1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary2Constraint(EvitaQLParser.ReferenceSummary2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary2Constraint(EvitaQLParser.ReferenceSummary2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary3Constraint(EvitaQLParser.ReferenceSummary3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary3Constraint(EvitaQLParser.ReferenceSummary3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary4Constraint(EvitaQLParser.ReferenceSummary4ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary4Constraint(EvitaQLParser.ReferenceSummary4ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary5Constraint(EvitaQLParser.ReferenceSummary5ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary5Constraint(EvitaQLParser.ReferenceSummary5ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary6Constraint(EvitaQLParser.ReferenceSummary6ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary6Constraint(EvitaQLParser.ReferenceSummary6ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummary7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary7Constraint(EvitaQLParser.ReferenceSummary7ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummary7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary7Constraint(EvitaQLParser.ReferenceSummary7ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms1Constraint(EvitaQLParser.ReferenceSummaryWithHistograms1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms1Constraint(EvitaQLParser.ReferenceSummaryWithHistograms1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms2Constraint(EvitaQLParser.ReferenceSummaryWithHistograms2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms2Constraint(EvitaQLParser.ReferenceSummaryWithHistograms2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms3Constraint(EvitaQLParser.ReferenceSummaryWithHistograms3ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms3Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms3Constraint(EvitaQLParser.ReferenceSummaryWithHistograms3ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms4Constraint(EvitaQLParser.ReferenceSummaryWithHistograms4ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms4Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms4Constraint(EvitaQLParser.ReferenceSummaryWithHistograms4ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms5Constraint(EvitaQLParser.ReferenceSummaryWithHistograms5ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms5Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms5Constraint(EvitaQLParser.ReferenceSummaryWithHistograms5ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms6Constraint(EvitaQLParser.ReferenceSummaryWithHistograms6ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms6Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms6Constraint(EvitaQLParser.ReferenceSummaryWithHistograms6ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryWithHistograms7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryWithHistograms7Constraint(EvitaQLParser.ReferenceSummaryWithHistograms7ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryWithHistograms7Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryWithHistograms7Constraint(EvitaQLParser.ReferenceSummaryWithHistograms7ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryOfReference1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryOfReference1Constraint(EvitaQLParser.ReferenceSummaryOfReference1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryOfReference1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryOfReference1Constraint(EvitaQLParser.ReferenceSummaryOfReference1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryOfReference2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryOfReference2Constraint(EvitaQLParser.ReferenceSummaryOfReference2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryOfReference2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryOfReference2Constraint(EvitaQLParser.ReferenceSummaryOfReference2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryOfReferenceWithHistograms1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryOfReferenceWithHistograms1Constraint(EvitaQLParser.ReferenceSummaryOfReferenceWithHistograms1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryOfReferenceWithHistograms1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryOfReferenceWithHistograms1Constraint(EvitaQLParser.ReferenceSummaryOfReferenceWithHistograms1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code referenceSummaryOfReferenceWithHistograms2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryOfReferenceWithHistograms2Constraint(EvitaQLParser.ReferenceSummaryOfReferenceWithHistograms2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code referenceSummaryOfReferenceWithHistograms2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryOfReferenceWithHistograms2Constraint(EvitaQLParser.ReferenceSummaryOfReferenceWithHistograms2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code histogramStatistics1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHistogramStatistics1Constraint(EvitaQLParser.HistogramStatistics1ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code histogramStatistics1Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHistogramStatistics1Constraint(EvitaQLParser.HistogramStatistics1ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code histogramStatistics2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHistogramStatistics2Constraint(EvitaQLParser.HistogramStatistics2ConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code histogramStatistics2Constraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHistogramStatistics2Constraint(EvitaQLParser.HistogramStatistics2ConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetGroupsConjunctionConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetGroupsConjunctionConstraint(EvitaQLParser.FacetGroupsConjunctionConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetGroupsConjunctionConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetGroupsConjunctionConstraint(EvitaQLParser.FacetGroupsConjunctionConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetGroupsDisjunctionConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetGroupsDisjunctionConstraint(EvitaQLParser.FacetGroupsDisjunctionConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetGroupsDisjunctionConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetGroupsDisjunctionConstraint(EvitaQLParser.FacetGroupsDisjunctionConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetGroupsNegationConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetGroupsNegationConstraint(EvitaQLParser.FacetGroupsNegationConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetGroupsNegationConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetGroupsNegationConstraint(EvitaQLParser.FacetGroupsNegationConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetGroupsExclusivityConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetGroupsExclusivityConstraint(EvitaQLParser.FacetGroupsExclusivityConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetGroupsExclusivityConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetGroupsExclusivityConstraint(EvitaQLParser.FacetGroupsExclusivityConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code facetCalculationRulesConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFacetCalculationRulesConstraint(EvitaQLParser.FacetCalculationRulesConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code facetCalculationRulesConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFacetCalculationRulesConstraint(EvitaQLParser.FacetCalculationRulesConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code attributeHistogramConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterAttributeHistogramConstraint(EvitaQLParser.AttributeHistogramConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code attributeHistogramConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitAttributeHistogramConstraint(EvitaQLParser.AttributeHistogramConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code priceHistogramConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterPriceHistogramConstraint(EvitaQLParser.PriceHistogramConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code priceHistogramConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitPriceHistogramConstraint(EvitaQLParser.PriceHistogramConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyDistanceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyDistanceConstraint(EvitaQLParser.HierarchyDistanceConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyDistanceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyDistanceConstraint(EvitaQLParser.HierarchyDistanceConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyLevelConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyLevelConstraint(EvitaQLParser.HierarchyLevelConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyLevelConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyLevelConstraint(EvitaQLParser.HierarchyLevelConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyNodeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyNodeConstraint(EvitaQLParser.HierarchyNodeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyNodeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyNodeConstraint(EvitaQLParser.HierarchyNodeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyStopAtConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyStopAtConstraint(EvitaQLParser.HierarchyStopAtConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyStopAtConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyStopAtConstraint(EvitaQLParser.HierarchyStopAtConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyStatisticsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyStatisticsConstraint(EvitaQLParser.HierarchyStatisticsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyStatisticsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyStatisticsConstraint(EvitaQLParser.HierarchyStatisticsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyFromRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyFromRootConstraint(EvitaQLParser.HierarchyFromRootConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyFromRootConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyFromRootConstraint(EvitaQLParser.HierarchyFromRootConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyFromNodeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyFromNodeConstraint(EvitaQLParser.HierarchyFromNodeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyFromNodeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyFromNodeConstraint(EvitaQLParser.HierarchyFromNodeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyChildrenConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyChildrenConstraint(EvitaQLParser.HierarchyChildrenConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyChildrenConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyChildrenConstraint(EvitaQLParser.HierarchyChildrenConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code emptyHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterEmptyHierarchySiblingsConstraint(EvitaQLParser.EmptyHierarchySiblingsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code emptyHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitEmptyHierarchySiblingsConstraint(EvitaQLParser.EmptyHierarchySiblingsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code basicHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchySiblingsConstraint(EvitaQLParser.BasicHierarchySiblingsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code basicHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchySiblingsConstraint(EvitaQLParser.BasicHierarchySiblingsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code fullHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchySiblingsConstraint(EvitaQLParser.FullHierarchySiblingsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code fullHierarchySiblingsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchySiblingsConstraint(EvitaQLParser.FullHierarchySiblingsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code spacingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterSpacingConstraint(EvitaQLParser.SpacingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code spacingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitSpacingConstraint(EvitaQLParser.SpacingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code gapConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterGapConstraint(EvitaQLParser.GapConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code gapConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitGapConstraint(EvitaQLParser.GapConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code hierarchyParentsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyParentsConstraint(EvitaQLParser.HierarchyParentsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code hierarchyParentsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyParentsConstraint(EvitaQLParser.HierarchyParentsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code basicHierarchyOfSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchyOfSelfConstraint(EvitaQLParser.BasicHierarchyOfSelfConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code basicHierarchyOfSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchyOfSelfConstraint(EvitaQLParser.BasicHierarchyOfSelfConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code fullHierarchyOfSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfSelfConstraint(EvitaQLParser.FullHierarchyOfSelfConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code fullHierarchyOfSelfConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfSelfConstraint(EvitaQLParser.FullHierarchyOfSelfConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code basicHierarchyOfReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchyOfReferenceConstraint(EvitaQLParser.BasicHierarchyOfReferenceConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code basicHierarchyOfReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchyOfReferenceConstraint(EvitaQLParser.BasicHierarchyOfReferenceConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code basicHierarchyOfReferenceWithBehaviourConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchyOfReferenceWithBehaviourConstraint(EvitaQLParser.BasicHierarchyOfReferenceWithBehaviourConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code basicHierarchyOfReferenceWithBehaviourConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchyOfReferenceWithBehaviourConstraint(EvitaQLParser.BasicHierarchyOfReferenceWithBehaviourConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code fullHierarchyOfReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfReferenceConstraint(EvitaQLParser.FullHierarchyOfReferenceConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code fullHierarchyOfReferenceConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfReferenceConstraint(EvitaQLParser.FullHierarchyOfReferenceConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code fullHierarchyOfReferenceWithBehaviourConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfReferenceWithBehaviourConstraint(EvitaQLParser.FullHierarchyOfReferenceWithBehaviourConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code fullHierarchyOfReferenceWithBehaviourConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfReferenceWithBehaviourConstraint(EvitaQLParser.FullHierarchyOfReferenceWithBehaviourConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryConstraint(EvitaQLParser.QueryTelemetryConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryConstraint(EvitaQLParser.QueryTelemetryConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryPlanConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryPlanConstraint(EvitaQLParser.QueryTelemetryPlanConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryPlanConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryPlanConstraint(EvitaQLParser.QueryTelemetryPlanConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryTextMatchingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryTextMatchingConstraint(EvitaQLParser.QueryTelemetryTextMatchingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryTextMatchingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryTextMatchingConstraint(EvitaQLParser.QueryTelemetryTextMatchingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryExpandedTermsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryExpandedTermsConstraint(EvitaQLParser.QueryTelemetryExpandedTermsConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryExpandedTermsConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryExpandedTermsConstraint(EvitaQLParser.QueryTelemetryExpandedTermsConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryTextRankingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryTextRankingConstraint(EvitaQLParser.QueryTelemetryTextRankingConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryTextRankingConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryTextRankingConstraint(EvitaQLParser.QueryTelemetryTextRankingConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code queryTelemetryExplainMissingPrimaryKeysConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterQueryTelemetryExplainMissingPrimaryKeysConstraint(EvitaQLParser.QueryTelemetryExplainMissingPrimaryKeysConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code queryTelemetryExplainMissingPrimaryKeysConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitQueryTelemetryExplainMissingPrimaryKeysConstraint(EvitaQLParser.QueryTelemetryExplainMissingPrimaryKeysConstraintContext ctx);
	/**
	 * Enter a parse tree produced by the {@code requireInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void enterRequireInScopeConstraint(EvitaQLParser.RequireInScopeConstraintContext ctx);
	/**
	 * Exit a parse tree produced by the {@code requireInScopeConstraint}
	 * labeled alternative in {@link EvitaQLParser#requireConstraint}.
	 * @param ctx the parse tree
	 */
	void exitRequireInScopeConstraint(EvitaQLParser.RequireInScopeConstraintContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#headConstraintList}.
	 * @param ctx the parse tree
	 */
	void enterHeadConstraintList(EvitaQLParser.HeadConstraintListContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#headConstraintList}.
	 * @param ctx the parse tree
	 */
	void exitHeadConstraintList(EvitaQLParser.HeadConstraintListContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#filterConstraintList}.
	 * @param ctx the parse tree
	 */
	void enterFilterConstraintList(EvitaQLParser.FilterConstraintListContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#filterConstraintList}.
	 * @param ctx the parse tree
	 */
	void exitFilterConstraintList(EvitaQLParser.FilterConstraintListContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#orderConstraintList}.
	 * @param ctx the parse tree
	 */
	void enterOrderConstraintList(EvitaQLParser.OrderConstraintListContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#orderConstraintList}.
	 * @param ctx the parse tree
	 */
	void exitOrderConstraintList(EvitaQLParser.OrderConstraintListContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#requireConstraintList}.
	 * @param ctx the parse tree
	 */
	void enterRequireConstraintList(EvitaQLParser.RequireConstraintListContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#requireConstraintList}.
	 * @param ctx the parse tree
	 */
	void exitRequireConstraintList(EvitaQLParser.RequireConstraintListContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#argsOpening}.
	 * @param ctx the parse tree
	 */
	void enterArgsOpening(EvitaQLParser.ArgsOpeningContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#argsOpening}.
	 * @param ctx the parse tree
	 */
	void exitArgsOpening(EvitaQLParser.ArgsOpeningContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#argsClosing}.
	 * @param ctx the parse tree
	 */
	void enterArgsClosing(EvitaQLParser.ArgsClosingContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#argsClosing}.
	 * @param ctx the parse tree
	 */
	void exitArgsClosing(EvitaQLParser.ArgsClosingContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#constraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterConstraintListArgs(EvitaQLParser.ConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#constraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitConstraintListArgs(EvitaQLParser.ConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#emptyArgs}.
	 * @param ctx the parse tree
	 */
	void enterEmptyArgs(EvitaQLParser.EmptyArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#emptyArgs}.
	 * @param ctx the parse tree
	 */
	void exitEmptyArgs(EvitaQLParser.EmptyArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#headConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterHeadConstraintListArgs(EvitaQLParser.HeadConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#headConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitHeadConstraintListArgs(EvitaQLParser.HeadConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#filterConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterFilterConstraintListArgs(EvitaQLParser.FilterConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#filterConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitFilterConstraintListArgs(EvitaQLParser.FilterConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#filterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterFilterConstraintArgs(EvitaQLParser.FilterConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#filterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitFilterConstraintArgs(EvitaQLParser.FilterConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#traverseOrderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterTraverseOrderConstraintListArgs(EvitaQLParser.TraverseOrderConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#traverseOrderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitTraverseOrderConstraintListArgs(EvitaQLParser.TraverseOrderConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#orderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterOrderConstraintListArgs(EvitaQLParser.OrderConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#orderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitOrderConstraintListArgs(EvitaQLParser.OrderConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#requireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterRequireConstraintArgs(EvitaQLParser.RequireConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#requireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitRequireConstraintArgs(EvitaQLParser.RequireConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#requireConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterRequireConstraintListArgs(EvitaQLParser.RequireConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#requireConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitRequireConstraintListArgs(EvitaQLParser.RequireConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierArgs(EvitaQLParser.ClassifierArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierArgs(EvitaQLParser.ClassifierArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithValueArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithValueArgs(EvitaQLParser.ClassifierWithValueArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithValueArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithValueArgs(EvitaQLParser.ClassifierWithValueArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithOptionalValueArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithOptionalValueArgs(EvitaQLParser.ClassifierWithOptionalValueArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithOptionalValueArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithOptionalValueArgs(EvitaQLParser.ClassifierWithOptionalValueArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithValueListArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithValueListArgs(EvitaQLParser.ClassifierWithValueListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithValueListArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithValueListArgs(EvitaQLParser.ClassifierWithValueListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithOptionalValueListArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithOptionalValueListArgs(EvitaQLParser.ClassifierWithOptionalValueListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithOptionalValueListArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithOptionalValueListArgs(EvitaQLParser.ClassifierWithOptionalValueListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithBetweenValuesArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithBetweenValuesArgs(EvitaQLParser.ClassifierWithBetweenValuesArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithBetweenValuesArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithBetweenValuesArgs(EvitaQLParser.ClassifierWithBetweenValuesArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#valueArgs}.
	 * @param ctx the parse tree
	 */
	void enterValueArgs(EvitaQLParser.ValueArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#valueArgs}.
	 * @param ctx the parse tree
	 */
	void exitValueArgs(EvitaQLParser.ValueArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#valueListArgs}.
	 * @param ctx the parse tree
	 */
	void enterValueListArgs(EvitaQLParser.ValueListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#valueListArgs}.
	 * @param ctx the parse tree
	 */
	void exitValueListArgs(EvitaQLParser.ValueListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#betweenValuesArgs}.
	 * @param ctx the parse tree
	 */
	void enterBetweenValuesArgs(EvitaQLParser.BetweenValuesArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#betweenValuesArgs}.
	 * @param ctx the parse tree
	 */
	void exitBetweenValuesArgs(EvitaQLParser.BetweenValuesArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierListArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierListArgs(EvitaQLParser.ClassifierListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierListArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierListArgs(EvitaQLParser.ClassifierListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithFilterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithFilterConstraintArgs(EvitaQLParser.ClassifierWithFilterConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithFilterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithFilterConstraintArgs(EvitaQLParser.ClassifierWithFilterConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithTwoFilterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithTwoFilterConstraintArgs(EvitaQLParser.ClassifierWithTwoFilterConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithTwoFilterConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithTwoFilterConstraintArgs(EvitaQLParser.ClassifierWithTwoFilterConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithHistogramHavingArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithHistogramHavingArgs(EvitaQLParser.ClassifierWithHistogramHavingArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithHistogramHavingArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithHistogramHavingArgs(EvitaQLParser.ClassifierWithHistogramHavingArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetGroupRelationArgs}.
	 * @param ctx the parse tree
	 */
	void enterFacetGroupRelationArgs(EvitaQLParser.FacetGroupRelationArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetGroupRelationArgs}.
	 * @param ctx the parse tree
	 */
	void exitFacetGroupRelationArgs(EvitaQLParser.FacetGroupRelationArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetCalculationRulesArgs}.
	 * @param ctx the parse tree
	 */
	void enterFacetCalculationRulesArgs(EvitaQLParser.FacetCalculationRulesArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetCalculationRulesArgs}.
	 * @param ctx the parse tree
	 */
	void exitFacetCalculationRulesArgs(EvitaQLParser.FacetCalculationRulesArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceWeightArgs}.
	 * @param ctx the parse tree
	 */
	void enterReferenceWeightArgs(EvitaQLParser.ReferenceWeightArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceWeightArgs}.
	 * @param ctx the parse tree
	 */
	void exitReferenceWeightArgs(EvitaQLParser.ReferenceWeightArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#classifierWithOrderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void enterClassifierWithOrderConstraintListArgs(EvitaQLParser.ClassifierWithOrderConstraintListArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#classifierWithOrderConstraintListArgs}.
	 * @param ctx the parse tree
	 */
	void exitClassifierWithOrderConstraintListArgs(EvitaQLParser.ClassifierWithOrderConstraintListArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyWithinConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinConstraintArgs(EvitaQLParser.HierarchyWithinConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyWithinConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinConstraintArgs(EvitaQLParser.HierarchyWithinConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyWithinSelfConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinSelfConstraintArgs(EvitaQLParser.HierarchyWithinSelfConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyWithinSelfConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinSelfConstraintArgs(EvitaQLParser.HierarchyWithinSelfConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyWithinRootConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinRootConstraintArgs(EvitaQLParser.HierarchyWithinRootConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyWithinRootConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinRootConstraintArgs(EvitaQLParser.HierarchyWithinRootConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyWithinRootSelfConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyWithinRootSelfConstraintArgs(EvitaQLParser.HierarchyWithinRootSelfConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyWithinRootSelfConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyWithinRootSelfConstraintArgs(EvitaQLParser.HierarchyWithinRootSelfConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#attributeSetExactArgs}.
	 * @param ctx the parse tree
	 */
	void enterAttributeSetExactArgs(EvitaQLParser.AttributeSetExactArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#attributeSetExactArgs}.
	 * @param ctx the parse tree
	 */
	void exitAttributeSetExactArgs(EvitaQLParser.AttributeSetExactArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#pageConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterPageConstraintArgs(EvitaQLParser.PageConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#pageConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitPageConstraintArgs(EvitaQLParser.PageConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#stripConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterStripConstraintArgs(EvitaQLParser.StripConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#stripConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitStripConstraintArgs(EvitaQLParser.StripConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#priceContentArgs}.
	 * @param ctx the parse tree
	 */
	void enterPriceContentArgs(EvitaQLParser.PriceContentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#priceContentArgs}.
	 * @param ctx the parse tree
	 */
	void exitPriceContentArgs(EvitaQLParser.PriceContentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent1Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent1Args(EvitaQLParser.SingleRefReferenceContent1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent1Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent1Args(EvitaQLParser.SingleRefReferenceContent1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent2Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent2Args(EvitaQLParser.SingleRefReferenceContent2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent2Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent2Args(EvitaQLParser.SingleRefReferenceContent2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent3Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent3Args(EvitaQLParser.SingleRefReferenceContent3ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent3Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent3Args(EvitaQLParser.SingleRefReferenceContent3ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent4Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent4Args(EvitaQLParser.SingleRefReferenceContent4ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent4Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent4Args(EvitaQLParser.SingleRefReferenceContent4ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent5Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent5Args(EvitaQLParser.SingleRefReferenceContent5ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent5Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent5Args(EvitaQLParser.SingleRefReferenceContent5ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent6Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent6Args(EvitaQLParser.SingleRefReferenceContent6ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent6Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent6Args(EvitaQLParser.SingleRefReferenceContent6ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent7Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent7Args(EvitaQLParser.SingleRefReferenceContent7ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent7Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent7Args(EvitaQLParser.SingleRefReferenceContent7ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent8Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContent8Args(EvitaQLParser.SingleRefReferenceContent8ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContent8Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContent8Args(EvitaQLParser.SingleRefReferenceContent8ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes0Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes0Args(EvitaQLParser.SingleRefReferenceContentWithAttributes0ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes0Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes0Args(EvitaQLParser.SingleRefReferenceContentWithAttributes0ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes1Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes1Args(EvitaQLParser.SingleRefReferenceContentWithAttributes1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes1Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes1Args(EvitaQLParser.SingleRefReferenceContentWithAttributes1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes2Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes2Args(EvitaQLParser.SingleRefReferenceContentWithAttributes2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes2Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes2Args(EvitaQLParser.SingleRefReferenceContentWithAttributes2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes3Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes3Args(EvitaQLParser.SingleRefReferenceContentWithAttributes3ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes3Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes3Args(EvitaQLParser.SingleRefReferenceContentWithAttributes3ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes4Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes4Args(EvitaQLParser.SingleRefReferenceContentWithAttributes4ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes4Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes4Args(EvitaQLParser.SingleRefReferenceContentWithAttributes4ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes5Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes5Args(EvitaQLParser.SingleRefReferenceContentWithAttributes5ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes5Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes5Args(EvitaQLParser.SingleRefReferenceContentWithAttributes5ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes6Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes6Args(EvitaQLParser.SingleRefReferenceContentWithAttributes6ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes6Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes6Args(EvitaQLParser.SingleRefReferenceContentWithAttributes6ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes7Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes7Args(EvitaQLParser.SingleRefReferenceContentWithAttributes7ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes7Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes7Args(EvitaQLParser.SingleRefReferenceContentWithAttributes7ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes8Args}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributes8Args(EvitaQLParser.SingleRefReferenceContentWithAttributes8ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributes8Args}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributes8Args(EvitaQLParser.SingleRefReferenceContentWithAttributes8ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#multipleRefsReferenceContentArgs}.
	 * @param ctx the parse tree
	 */
	void enterMultipleRefsReferenceContentArgs(EvitaQLParser.MultipleRefsReferenceContentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#multipleRefsReferenceContentArgs}.
	 * @param ctx the parse tree
	 */
	void exitMultipleRefsReferenceContentArgs(EvitaQLParser.MultipleRefsReferenceContentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#allRefsReferenceContentArgs}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsReferenceContentArgs(EvitaQLParser.AllRefsReferenceContentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#allRefsReferenceContentArgs}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsReferenceContentArgs(EvitaQLParser.AllRefsReferenceContentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent1Args}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent1Args(EvitaQLParser.AllRefsWithAttributesReferenceContent1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent1Args}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent1Args(EvitaQLParser.AllRefsWithAttributesReferenceContent1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent2Args}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent2Args(EvitaQLParser.AllRefsWithAttributesReferenceContent2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent2Args}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent2Args(EvitaQLParser.AllRefsWithAttributesReferenceContent2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent3Args}.
	 * @param ctx the parse tree
	 */
	void enterAllRefsWithAttributesReferenceContent3Args(EvitaQLParser.AllRefsWithAttributesReferenceContent3ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#allRefsWithAttributesReferenceContent3Args}.
	 * @param ctx the parse tree
	 */
	void exitAllRefsWithAttributesReferenceContent3Args(EvitaQLParser.AllRefsWithAttributesReferenceContent3ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRequireHierarchyContentArgs}.
	 * @param ctx the parse tree
	 */
	void enterSingleRequireHierarchyContentArgs(EvitaQLParser.SingleRequireHierarchyContentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRequireHierarchyContentArgs}.
	 * @param ctx the parse tree
	 */
	void exitSingleRequireHierarchyContentArgs(EvitaQLParser.SingleRequireHierarchyContentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#allRequiresHierarchyContentArgs}.
	 * @param ctx the parse tree
	 */
	void enterAllRequiresHierarchyContentArgs(EvitaQLParser.AllRequiresHierarchyContentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#allRequiresHierarchyContentArgs}.
	 * @param ctx the parse tree
	 */
	void exitAllRequiresHierarchyContentArgs(EvitaQLParser.AllRequiresHierarchyContentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary1Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary1Args(EvitaQLParser.FacetSummary1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary1Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary1Args(EvitaQLParser.FacetSummary1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary2Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary2Args(EvitaQLParser.FacetSummary2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary2Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary2Args(EvitaQLParser.FacetSummary2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary3Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary3Args(EvitaQLParser.FacetSummary3ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary3Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary3Args(EvitaQLParser.FacetSummary3ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary4Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary4Args(EvitaQLParser.FacetSummary4ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary4Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary4Args(EvitaQLParser.FacetSummary4ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary5Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary5Args(EvitaQLParser.FacetSummary5ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary5Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary5Args(EvitaQLParser.FacetSummary5ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary6Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary6Args(EvitaQLParser.FacetSummary6ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary6Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary6Args(EvitaQLParser.FacetSummary6ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummary7Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummary7Args(EvitaQLParser.FacetSummary7ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummary7Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummary7Args(EvitaQLParser.FacetSummary7ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummaryOfReference2Args}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryOfReference2Args(EvitaQLParser.FacetSummaryOfReference2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummaryOfReference2Args}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryOfReference2Args(EvitaQLParser.FacetSummaryOfReference2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummaryRequirementsArgs}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryRequirementsArgs(EvitaQLParser.FacetSummaryRequirementsArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummaryRequirementsArgs}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryRequirementsArgs(EvitaQLParser.FacetSummaryRequirementsArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummaryFilterArgs}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryFilterArgs(EvitaQLParser.FacetSummaryFilterArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummaryFilterArgs}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryFilterArgs(EvitaQLParser.FacetSummaryFilterArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#facetSummaryOrderArgs}.
	 * @param ctx the parse tree
	 */
	void enterFacetSummaryOrderArgs(EvitaQLParser.FacetSummaryOrderArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#facetSummaryOrderArgs}.
	 * @param ctx the parse tree
	 */
	void exitFacetSummaryOrderArgs(EvitaQLParser.FacetSummaryOrderArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary1Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary1Args(EvitaQLParser.ReferenceSummary1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary1Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary1Args(EvitaQLParser.ReferenceSummary1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary2Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary2Args(EvitaQLParser.ReferenceSummary2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary2Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary2Args(EvitaQLParser.ReferenceSummary2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary3Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary3Args(EvitaQLParser.ReferenceSummary3ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary3Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary3Args(EvitaQLParser.ReferenceSummary3ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary4Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary4Args(EvitaQLParser.ReferenceSummary4ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary4Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary4Args(EvitaQLParser.ReferenceSummary4ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary5Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary5Args(EvitaQLParser.ReferenceSummary5ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary5Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary5Args(EvitaQLParser.ReferenceSummary5ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary6Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary6Args(EvitaQLParser.ReferenceSummary6ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary6Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary6Args(EvitaQLParser.ReferenceSummary6ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummary7Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummary7Args(EvitaQLParser.ReferenceSummary7ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummary7Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummary7Args(EvitaQLParser.ReferenceSummary7ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummaryOfReference2Args}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryOfReference2Args(EvitaQLParser.ReferenceSummaryOfReference2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummaryOfReference2Args}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryOfReference2Args(EvitaQLParser.ReferenceSummaryOfReference2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#referenceSummaryRequirementsArgs}.
	 * @param ctx the parse tree
	 */
	void enterReferenceSummaryRequirementsArgs(EvitaQLParser.ReferenceSummaryRequirementsArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#referenceSummaryRequirementsArgs}.
	 * @param ctx the parse tree
	 */
	void exitReferenceSummaryRequirementsArgs(EvitaQLParser.ReferenceSummaryRequirementsArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#histogramStatistics1Args}.
	 * @param ctx the parse tree
	 */
	void enterHistogramStatistics1Args(EvitaQLParser.HistogramStatistics1ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#histogramStatistics1Args}.
	 * @param ctx the parse tree
	 */
	void exitHistogramStatistics1Args(EvitaQLParser.HistogramStatistics1ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#histogramStatistics2Args}.
	 * @param ctx the parse tree
	 */
	void enterHistogramStatistics2Args(EvitaQLParser.HistogramStatistics2ArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#histogramStatistics2Args}.
	 * @param ctx the parse tree
	 */
	void exitHistogramStatistics2Args(EvitaQLParser.HistogramStatistics2ArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#attributeHistogramArgs}.
	 * @param ctx the parse tree
	 */
	void enterAttributeHistogramArgs(EvitaQLParser.AttributeHistogramArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#attributeHistogramArgs}.
	 * @param ctx the parse tree
	 */
	void exitAttributeHistogramArgs(EvitaQLParser.AttributeHistogramArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#priceHistogramArgs}.
	 * @param ctx the parse tree
	 */
	void enterPriceHistogramArgs(EvitaQLParser.PriceHistogramArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#priceHistogramArgs}.
	 * @param ctx the parse tree
	 */
	void exitPriceHistogramArgs(EvitaQLParser.PriceHistogramArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyStatisticsArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyStatisticsArgs(EvitaQLParser.HierarchyStatisticsArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyStatisticsArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyStatisticsArgs(EvitaQLParser.HierarchyStatisticsArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyRequireConstraintArgs(EvitaQLParser.HierarchyRequireConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyRequireConstraintArgs(EvitaQLParser.HierarchyRequireConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#hierarchyFromNodeArgs}.
	 * @param ctx the parse tree
	 */
	void enterHierarchyFromNodeArgs(EvitaQLParser.HierarchyFromNodeArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#hierarchyFromNodeArgs}.
	 * @param ctx the parse tree
	 */
	void exitHierarchyFromNodeArgs(EvitaQLParser.HierarchyFromNodeArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#fullHierarchyOfSelfArgs}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfSelfArgs(EvitaQLParser.FullHierarchyOfSelfArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#fullHierarchyOfSelfArgs}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfSelfArgs(EvitaQLParser.FullHierarchyOfSelfArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#basicHierarchyOfReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchyOfReferenceArgs(EvitaQLParser.BasicHierarchyOfReferenceArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#basicHierarchyOfReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchyOfReferenceArgs(EvitaQLParser.BasicHierarchyOfReferenceArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#basicHierarchyOfReferenceWithBehaviourArgs}.
	 * @param ctx the parse tree
	 */
	void enterBasicHierarchyOfReferenceWithBehaviourArgs(EvitaQLParser.BasicHierarchyOfReferenceWithBehaviourArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#basicHierarchyOfReferenceWithBehaviourArgs}.
	 * @param ctx the parse tree
	 */
	void exitBasicHierarchyOfReferenceWithBehaviourArgs(EvitaQLParser.BasicHierarchyOfReferenceWithBehaviourArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#fullHierarchyOfReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfReferenceArgs(EvitaQLParser.FullHierarchyOfReferenceArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#fullHierarchyOfReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfReferenceArgs(EvitaQLParser.FullHierarchyOfReferenceArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#fullHierarchyOfReferenceWithBehaviourArgs}.
	 * @param ctx the parse tree
	 */
	void enterFullHierarchyOfReferenceWithBehaviourArgs(EvitaQLParser.FullHierarchyOfReferenceWithBehaviourArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#fullHierarchyOfReferenceWithBehaviourArgs}.
	 * @param ctx the parse tree
	 */
	void exitFullHierarchyOfReferenceWithBehaviourArgs(EvitaQLParser.FullHierarchyOfReferenceWithBehaviourArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#spacingRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterSpacingRequireConstraintArgs(EvitaQLParser.SpacingRequireConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#spacingRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitSpacingRequireConstraintArgs(EvitaQLParser.SpacingRequireConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#gapRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void enterGapRequireConstraintArgs(EvitaQLParser.GapRequireConstraintArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#gapRequireConstraintArgs}.
	 * @param ctx the parse tree
	 */
	void exitGapRequireConstraintArgs(EvitaQLParser.GapRequireConstraintArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#segmentArgs}.
	 * @param ctx the parse tree
	 */
	void enterSegmentArgs(EvitaQLParser.SegmentArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#segmentArgs}.
	 * @param ctx the parse tree
	 */
	void exitSegmentArgs(EvitaQLParser.SegmentArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#inScopeFilterArgs}.
	 * @param ctx the parse tree
	 */
	void enterInScopeFilterArgs(EvitaQLParser.InScopeFilterArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#inScopeFilterArgs}.
	 * @param ctx the parse tree
	 */
	void exitInScopeFilterArgs(EvitaQLParser.InScopeFilterArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#textReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void enterTextReferenceArgs(EvitaQLParser.TextReferenceArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#textReferenceArgs}.
	 * @param ctx the parse tree
	 */
	void exitTextReferenceArgs(EvitaQLParser.TextReferenceArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#textMatchesArgs}.
	 * @param ctx the parse tree
	 */
	void enterTextMatchesArgs(EvitaQLParser.TextMatchesArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#textMatchesArgs}.
	 * @param ctx the parse tree
	 */
	void exitTextMatchesArgs(EvitaQLParser.TextMatchesArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#inScopeOrderArgs}.
	 * @param ctx the parse tree
	 */
	void enterInScopeOrderArgs(EvitaQLParser.InScopeOrderArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#inScopeOrderArgs}.
	 * @param ctx the parse tree
	 */
	void exitInScopeOrderArgs(EvitaQLParser.InScopeOrderArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#inScopeRequireArgs}.
	 * @param ctx the parse tree
	 */
	void enterInScopeRequireArgs(EvitaQLParser.InScopeRequireArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#inScopeRequireArgs}.
	 * @param ctx the parse tree
	 */
	void exitInScopeRequireArgs(EvitaQLParser.InScopeRequireArgsContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#positionalParameter}.
	 * @param ctx the parse tree
	 */
	void enterPositionalParameter(EvitaQLParser.PositionalParameterContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#positionalParameter}.
	 * @param ctx the parse tree
	 */
	void exitPositionalParameter(EvitaQLParser.PositionalParameterContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#namedParameter}.
	 * @param ctx the parse tree
	 */
	void enterNamedParameter(EvitaQLParser.NamedParameterContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#namedParameter}.
	 * @param ctx the parse tree
	 */
	void exitNamedParameter(EvitaQLParser.NamedParameterContext ctx);
	/**
	 * Enter a parse tree produced by the {@code positionalParameterVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void enterPositionalParameterVariadicValueTokens(EvitaQLParser.PositionalParameterVariadicValueTokensContext ctx);
	/**
	 * Exit a parse tree produced by the {@code positionalParameterVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void exitPositionalParameterVariadicValueTokens(EvitaQLParser.PositionalParameterVariadicValueTokensContext ctx);
	/**
	 * Enter a parse tree produced by the {@code namedParameterVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void enterNamedParameterVariadicValueTokens(EvitaQLParser.NamedParameterVariadicValueTokensContext ctx);
	/**
	 * Exit a parse tree produced by the {@code namedParameterVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void exitNamedParameterVariadicValueTokens(EvitaQLParser.NamedParameterVariadicValueTokensContext ctx);
	/**
	 * Enter a parse tree produced by the {@code explicitVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void enterExplicitVariadicValueTokens(EvitaQLParser.ExplicitVariadicValueTokensContext ctx);
	/**
	 * Exit a parse tree produced by the {@code explicitVariadicValueTokens}
	 * labeled alternative in {@link EvitaQLParser#variadicValueTokens}.
	 * @param ctx the parse tree
	 */
	void exitExplicitVariadicValueTokens(EvitaQLParser.ExplicitVariadicValueTokensContext ctx);
	/**
	 * Enter a parse tree produced by the {@code positionalParameterValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterPositionalParameterValueToken(EvitaQLParser.PositionalParameterValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code positionalParameterValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitPositionalParameterValueToken(EvitaQLParser.PositionalParameterValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code namedParameterValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterNamedParameterValueToken(EvitaQLParser.NamedParameterValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code namedParameterValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitNamedParameterValueToken(EvitaQLParser.NamedParameterValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code stringValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterStringValueToken(EvitaQLParser.StringValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code stringValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitStringValueToken(EvitaQLParser.StringValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code intValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterIntValueToken(EvitaQLParser.IntValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code intValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitIntValueToken(EvitaQLParser.IntValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code floatValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterFloatValueToken(EvitaQLParser.FloatValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code floatValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitFloatValueToken(EvitaQLParser.FloatValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code booleanValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterBooleanValueToken(EvitaQLParser.BooleanValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code booleanValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitBooleanValueToken(EvitaQLParser.BooleanValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code dateValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterDateValueToken(EvitaQLParser.DateValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code dateValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitDateValueToken(EvitaQLParser.DateValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code timeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterTimeValueToken(EvitaQLParser.TimeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code timeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitTimeValueToken(EvitaQLParser.TimeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code dateTimeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterDateTimeValueToken(EvitaQLParser.DateTimeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code dateTimeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitDateTimeValueToken(EvitaQLParser.DateTimeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code offsetDateTimeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterOffsetDateTimeValueToken(EvitaQLParser.OffsetDateTimeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code offsetDateTimeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitOffsetDateTimeValueToken(EvitaQLParser.OffsetDateTimeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code floatNumberRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterFloatNumberRangeValueToken(EvitaQLParser.FloatNumberRangeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code floatNumberRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitFloatNumberRangeValueToken(EvitaQLParser.FloatNumberRangeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code intNumberRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterIntNumberRangeValueToken(EvitaQLParser.IntNumberRangeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code intNumberRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitIntNumberRangeValueToken(EvitaQLParser.IntNumberRangeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code dateTimeRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterDateTimeRangeValueToken(EvitaQLParser.DateTimeRangeValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code dateTimeRangeValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitDateTimeRangeValueToken(EvitaQLParser.DateTimeRangeValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code uuidValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterUuidValueToken(EvitaQLParser.UuidValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code uuidValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitUuidValueToken(EvitaQLParser.UuidValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by the {@code enumValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void enterEnumValueToken(EvitaQLParser.EnumValueTokenContext ctx);
	/**
	 * Exit a parse tree produced by the {@code enumValueToken}
	 * labeled alternative in {@link EvitaQLParser#valueToken}.
	 * @param ctx the parse tree
	 */
	void exitEnumValueToken(EvitaQLParser.EnumValueTokenContext ctx);
	/**
	 * Enter a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributeNamesArgs}.
	 * @param ctx the parse tree
	 */
	void enterSingleRefReferenceContentWithAttributeNamesArgs(EvitaQLParser.SingleRefReferenceContentWithAttributeNamesArgsContext ctx);
	/**
	 * Exit a parse tree produced by {@link EvitaQLParser#singleRefReferenceContentWithAttributeNamesArgs}.
	 * @param ctx the parse tree
	 */
	void exitSingleRefReferenceContentWithAttributeNamesArgs(EvitaQLParser.SingleRefReferenceContentWithAttributeNamesArgsContext ctx);
}