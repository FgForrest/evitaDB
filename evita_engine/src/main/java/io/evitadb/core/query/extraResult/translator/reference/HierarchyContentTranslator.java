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

package io.evitadb.core.query.extraResult.translator.reference;

import io.evitadb.api.exception.HierarchyContentMisplacedException;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.require.HierarchyContent;
import io.evitadb.api.query.require.HierarchyNode;
import io.evitadb.api.query.require.HierarchyStopAt;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.structure.ReferenceFetcher;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.extraResult.ExtraResultPlanningVisitor;
import io.evitadb.core.query.extraResult.ExtraResultProducer;
import io.evitadb.core.query.extraResult.translator.RequireConstraintTranslator;
import io.evitadb.core.query.extraResult.translator.hierarchyStatistics.AbstractHierarchyTranslator.TraversalDirection;
import io.evitadb.dataType.Scope;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.evitadb.core.query.extraResult.translator.hierarchyStatistics.AbstractHierarchyTranslator.stopAtConstraintToPredicate;

/**
 * This implementation of {@link RequireConstraintTranslator} adds only a requirement for prefetching references when
 * {@link HierarchyContent} requirement is encountered. This requirement signalizes that we would need to use
 * the {@link ReferenceFetcher} implementation to fetch referenced entities, and we'd need the information about entity
 * references already present at that moment.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class HierarchyContentTranslator implements RequireConstraintTranslator<HierarchyContent> {

	@Nullable
	@Override
	public ExtraResultProducer createProducer(@Nonnull HierarchyContent hierarchyContent, @Nonnull ExtraResultPlanningVisitor extraResultPlanningVisitor) {
		if (extraResultPlanningVisitor.isEntityTypeKnown()) {
			final Optional<EntitySchemaContract> entitySchema = extraResultPlanningVisitor.getCurrentEntitySchema();
			Assert.isTrue(
				entitySchema.isPresent(),
				() -> new HierarchyContentMisplacedException(
					extraResultPlanningVisitor.getEntityContentRequireChain(hierarchyContent)
				)
			);
			verifyStopAtNode(hierarchyContent, entitySchema.get(), extraResultPlanningVisitor);
		}
		if (extraResultPlanningVisitor.isScopeOfQueriedEntity()) {
			extraResultPlanningVisitor.addRequirementToPrefetch(hierarchyContent);
		}
		return null;
	}

	/**
	 * Checks the node filter of the `stopAt(node(...))` bound of the parents against the schema, in every scope the
	 * parents are walked in. The parents are walked only while an entity is fetched, and only for an entity that has a
	 * parent - so the filter would otherwise be checked or not depending on the data the query returns. It is
	 * translated here over the global index of each scope, or over an empty index of a scope holding no entity of the
	 * type. An enclosing schema check uses empty indexes in every scope. The translation uses the fetch locale
	 * ({@link ExtraResultPlanningVisitor#getEntityFetchRequest}), and the schema capabilities it requests are passed on
	 * to the owner's planning context, which records them for the query.
	 *
	 * The default for walking parents is the processing scopes, which below the main fetch are the query's searched
	 * scopes. An explicit pair from an enclosing `referenceContent` supplies the scopes searched by the walk and the
	 * scopes the node filter may name in `inScope` ({@link ReferenceContentTranslator#resolveOwnerScope}).
	 * A deeper inheriting level retains the outer pair.
	 *
	 * @param hierarchyContent           the requirement whose bound is checked
	 * @param entitySchema               the schema of the entity whose parents are fetched
	 * @param extraResultPlanningVisitor the visitor planning the requirement
	 */
	private static void verifyStopAtNode(
		@Nonnull HierarchyContent hierarchyContent,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ExtraResultPlanningVisitor extraResultPlanningVisitor
	) {
		final HierarchyStopAt stopAt = hierarchyContent.getStopAt().orElse(null);
		if (stopAt != null && stopAt.getStopAtDefinition() instanceof HierarchyNode && entitySchema.isWithHierarchy()) {
			final QueryPlanningContext ownerContext = extraResultPlanningVisitor.getQueryContext();
			final EvitaRequest bodyRequest = extraResultPlanningVisitor.getEntityFetchRequest(hierarchyContent);
			final QueryUtils.ReferenceBodyScopes bodyScope =
				ReferenceContentTranslator.resolveOwnerScope(hierarchyContent, extraResultPlanningVisitor);
			final Set<Scope> scopes = bodyScope == null ?
				extraResultPlanningVisitor.getProcessingScope().getScopes() : bodyScope.scopes();
			final EvitaRequest checkRequest = bodyScope == null ?
				bodyRequest.deriveCopyWith(
					entitySchema.getName(), null, null, bodyRequest.getRequiredOrImplicitLocale(), scopes
				) :
				bodyRequest.deriveCopyWith(
					entitySchema.getName(), null, null, bodyRequest.getRequiredOrImplicitLocale(),
					scopes, bodyScope.requestedScopes()
				);
			final QueryPlanningContext queryContext = ownerContext
				.getEntityCollectionOrThrowException(entitySchema.getName(), "check fetched hierarchy bounds")
				.createQueryContext(ownerContext, checkRequest, Objects.requireNonNull(ownerContext.getEvitaSession()));
			for (final Scope scope : scopes) {
				stopAtConstraintToPredicate(
					TraversalDirection.BOTTOM_UP,
					stopAt,
					queryContext,
					queryContext.isConstraintCheckOnly() ?
						GlobalEntityIndex.createEmptyIndex(entitySchema.getName(), scope) :
						queryContext.getGlobalEntityIndexIfExists(entitySchema.getName(), scope)
							.orElseGet(() -> GlobalEntityIndex.createEmptyIndex(entitySchema.getName(), scope)),
					entitySchema,
					null
				);
			}
			for (final SchemaCapabilityUsage capability : queryContext.drainRequestedCapabilities()) {
				ownerContext.registerRequestedCapability(capability);
			}
		}
	}

}
