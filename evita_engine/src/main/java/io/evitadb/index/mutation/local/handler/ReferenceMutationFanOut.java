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

package io.evitadb.index.mutation.local.handler;

import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.IndexType;
import io.evitadb.index.mutation.local.EntityIndexLocalMutationExecutor;
import io.evitadb.index.mutation.local.EntityIndexLocalMutationExecutor.Target;
import io.evitadb.index.mutation.local.FulltextIndexMutator;
import io.evitadb.index.mutation.local.PartitionWriteKind;
import io.evitadb.index.mutation.local.ReferenceIndexConsumer;
import io.evitadb.index.mutation.local.ReferenceIndexMutator;

import javax.annotation.Nonnull;
import java.util.function.Predicate;

/**
 * Shared orchestration for the five concrete reference-mutation handlers. Uses per-reference
 * fan-out (`fanOutPerReference` with `IterationPath.BOTH`) because the consumer is keyed by the
 * individual reference key — facet add/remove must fire once per reference, even when N sibling
 * references resolve to the same shared `ReducedGroupEntityIndex`. The unique-per-index variant
 * would lose facet entries for the siblings folded into the dedup.
 *
 * The type-specific work lives inside `executor.updateReferences` (cross-reference paths) and
 * `executor.updateReferencesInReferenceIndex` (this-reference paths); both still dispatch on the
 * concrete mutation type because they are shared helpers, not per-mutation entry points.
 *
 * Before any of that, every reference mutation reaches the fulltext indexes of the global index through
 * {@link FulltextIndexMutator#executeReferenceMutation}, whether the reference is indexed or not.
 */
final class ReferenceMutationFanOut {

	/**
	 * Prevents instantiation of the shared reference orchestration.
	 */
	private ReferenceMutationFanOut() {
		// no instances
	}

	/**
	 * Applies the reference mutation to the indexes of the entity:
	 *
	 * - first the fulltext indexes of the global index, **before** the `isIndexedInScope` early return, so a
	 *   reference that is not indexed still contributes its searchable attributes to their union;
	 * - then, for an indexed reference only, the global and reference indexes and the per-reference fan-out over the
	 *   reduced indexes;
	 * - finally the deferred re-evaluation of facet expressions and histograms that depend on a changed reference
	 *   attribute.
	 *
	 * Applies the reference's own index changes, including the withdrawal - or, for an entity removed entirely, the
	 * removal - of its histogram values before handler cleanup, then fans out facet updates to other reference
	 * indexes and defers relevant facet expression re-evaluations.
	 *
	 * @param mutation    the reference mutation
	 * @param executor    the executor of the entity mutation
	 * @param globalIndex the global index of the scope being written
	 */
	static void apply(
		@Nonnull ReferenceMutation<?> mutation,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		final ReferenceKey referenceKey = mutation.getReferenceKey();
		// the fulltext index unites a searchable reference attribute in the global index, which keeps it whether the
		// reference itself is indexed or not
		FulltextIndexMutator.executeReferenceMutation(executor, globalIndex, mutation);
		final ReferenceSchemaContract referenceSchema =
			executor.getEntitySchema().getReferenceOrThrowException(referenceKey.referenceName());
		if (!referenceSchema.isIndexedInScope(executor.getScope())) {
			return;
		}
		if (!executor.updateReferences(mutation, globalIndex)) {
			// A surviving row of the same target and group still supplies the facet in sibling indexes.
			return;
		}
		final ReferenceIndexConsumer crossRefConsumer =
			(theReferenceSchema, indexForRemoval, indexForUpsert) -> executor.updateReferencesInReferenceIndex(
				mutation, theReferenceSchema,
				indexForRemoval,
				indexForUpsert
			);
		// updateReferences handled the mutated row's own partition. Other representative partitions carry its
		// target's facet as well, but this fan-out has no facet write for a reference attribute mutation.
		final boolean fanOutToSameTarget = referenceSchema.getCardinality().allowsDuplicates() &&
			referenceSchema.isFacetedInScope(executor.getScope()) && !(mutation instanceof ReferenceAttributeMutation);
		final Predicate<ReferenceContract> crossRefPredicate = fanOutToSameTarget ?
			row -> !ComparableReferenceKey.isEquivalent(referenceKey, row.getReferenceKey()) :
			row -> !referenceKey.equalsInGeneral(row.getReferenceKey());
		final boolean presenceExpected = !(mutation instanceof InsertReferenceMutation);
		executor.fanOutPerReference(
			ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
			crossRefConsumer, crossRefPredicate, presenceExpected,
			ReferenceIndexMutator.IterationPath.BOTH,
			// a facet or a facet group enters the other partitions; the attribute change writes nothing into them
			mutation instanceof InsertReferenceMutation || mutation instanceof SetReferenceGroupMutation ?
				PartitionWriteKind.ADDING : PartitionWriteKind.REMOVING,
			fanOutToSameTarget ? referenceKey : null
		);
		// defer re-evaluation to after storage write so expression reads updated reference attributes
		if (executor.hasFacetExpressionTriggers() && mutation instanceof ReferenceAttributeMutation ram) {
			final String mutatedAttrName = ram.getAttributeKey().attributeName();
			final int entityPK = executor.getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING);
			final String mutatedRefName = referenceKey.referenceName();
			executor.deferExpressionReEvaluation(
				() -> ReferenceIndexMutator.reEvaluateFacetExpressionsInAllIndexes(
					globalIndex, executor, entityPK,
					trigger -> mutatedRefName.equals(trigger.getReferenceName())
						&& trigger.getLocalReferenceAttributes().contains(mutatedAttrName)
				)
			);
		}
	}

}
