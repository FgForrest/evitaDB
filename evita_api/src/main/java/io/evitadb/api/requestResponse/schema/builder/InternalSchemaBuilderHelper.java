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

package io.evitadb.api.requestResponse.schema.builder;

import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaEditor;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor;
import io.evitadb.api.requestResponse.schema.NamedSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract.AttributeElement;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaValidator;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.AssociatedDataSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.AttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CombinableCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CombinableLocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CreateMutation;
import io.evitadb.api.requestResponse.schema.mutation.EntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.NamedSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.SchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.SortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.ModifySortableAttributeCompoundSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexType;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaIndexedMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaSearchableThroughMutation;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NamingConvention;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Array;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Interface contains shared logic both for {@link CatalogSchemaEditor} and {@link EntitySchemaEditor}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public interface InternalSchemaBuilderHelper {

	/**
	 * Method does the real heavy lifting of adding the mutation to the existing set of mutations.
	 * This method is quite slow - it has addition factorial complexity O(n!+). For each added mutation we need to
	 * compute combination result with all previous mutations.
	 *
	 * A rename makes one name stand for two elements, so a new mutation addressing a renamed element is never combined
	 * with the rename or with a mutation collected before it (see {@link #isRenamedSince(List, int, SchemaMutation)}),
	 * and a mutation whose combiner judges it against the base schema is not combined at all once its name was
	 * renamed (see {@link #isJudgedAgainstBaseSchema(SchemaMutation)}).
	 *
	 * A combination that would move a statement across a later mutation whose validity depends on their order is
	 * skipped as well (see {@link #isOrderedSince(List, int, SchemaMutation)}): the collected mutation keeps its
	 * position, and when it would have been absorbed into the new one, the merged statement is appended in place of
	 * the new one, so the replay keeps both the order and the accumulated effect.
	 *
	 * @param mutationType      type class required for Java generics array creation
	 * @param combiner          function that combines an existing mutation with a new mutation
	 * @param existingMutations set of existing mutations in the pipeline
	 * @param newMutations      array of new mutations we want to add to the pipeline
	 * @param <T>               mutation type parameter required by Java generics constraints
	 * @return mutation impact to signalize that the pipeline was modified and the cached schema needs to be recalculated
	 */
	@Nonnull
	@SafeVarargs
	private static <T extends SchemaMutation> MutationImpact addMutations(
		@Nonnull Class<T> mutationType,
		@Nonnull BiFunction<T, T, MutationCombinationResult<T>> combiner,
		@Nonnull List<T> existingMutations,
		@Nonnull T... newMutations
	) {
		MutationImpact schemaUpdated = MutationImpact.NO_IMPACT;
		// go through all new mutations
		for (T newMutation : newMutations) {
			if (newMutation instanceof CombinableLocalEntitySchemaMutation || newMutation instanceof CombinableCatalogSchemaMutation) {
				final List<MutationReplacement<T>> replacements = new LinkedList<>();
				// for each - traverse all existing mutations
				@SuppressWarnings("unchecked")
				T[] mutationsToExamine = (T[]) Array.newInstance(mutationType, 1);
				mutationsToExamine[0] = newMutation;

				do {
					final T[] mutationsToGoThrough = Arrays.copyOf(mutationsToExamine, mutationsToExamine.length);
					mutationsToExamine = null;
					boolean discarded = false;
					// a combination that queues mutations for the next round ends this one, because the rest of this
					// round is queued with them: examining it here as well would append mutations the next round
					// examines again, where they meet themselves and queue each other forever, and a second queueing
					// in this round would overwrite the first one, losing the mutations it queued
					for (int i = 0; i < mutationsToGoThrough.length && mutationsToExamine == null; i++) {
						T examinedMutation = mutationsToGoThrough[i];
						// the merged statement of the latest combination skipped to keep a dependent mutation in order
						T orderedReplacement = null;
						// a combiner judging against the base schema must not see a name the pipeline renames
						final boolean combinable = !isJudgedAgainstBaseSchema(examinedMutation) ||
							!isRenamedSince(existingMutations, 0, examinedMutation);
						final Iterator<T> existingIt = existingMutations.iterator();
						int index = -1;
						while (combinable && existingIt.hasNext()) {
							index++;
							final T existingMutation = existingIt.next();
							// a rename since the existing mutation makes the shared name stand for two different elements
							if (isRenamedSince(existingMutations, index, examinedMutation)) {
								continue;
							}
							// and try to combine them together
							final MutationCombinationResult<T> combinationResult = combiner.apply(
								existingMutation, examinedMutation
							);
							if (combinationResult != null &&
								isOrderedSince(existingMutations, index + 1, examinedMutation)) {
								// a mutation collected in between depends on the order, so the existing one stays put;
								// only a statement added by the caller may stand in for the merge, a re-examined one
								// already carries the state collected after the existing mutation
								orderedReplacement = examinedMutation == newMutation ?
									getMergedStatement(combinationResult) : null;
								continue;
							}
							if (combinationResult != null) {
								discarded = combinationResult.discarded();
								// now check the result
								if (combinationResult.origin() == null) {
									// or we may find out that the new mutation makes previous mutation obsolete
									existingIt.remove();
									index--;
									schemaUpdated = updateMutationImpactInternal(schemaUpdated, MutationImpact.MODIFIED_PREVIOUS);
									examinedMutation = null;
								} else if (combinationResult.origin() != existingMutation) {
									// or we may find out that the new mutation makes previous mutation partially obsolete
									replacements.add(new MutationReplacement<>(index, combinationResult.origin()));
									examinedMutation = null;
								}
								// we may find out that the new mutation is not necessary, or partially not necessary
								if (ArrayUtils.isEmpty(combinationResult.current())) {
									break;
								} else if (combinationResult.current().length == 1 && combinationResult.current()[0] == examinedMutation) {
									// continue with this mutation
								} else {
									//noinspection unchecked
									mutationsToExamine = ArrayUtils.mergeArrays(
										Arrays.copyOfRange(mutationsToGoThrough, i + 1, mutationsToGoThrough.length),
										combinationResult.current()
									);
									break;
								}
							}
						}
						if (!discarded) {
							// replace all partially obsolete existing mutations outside the loop to avoid ConcurrentModificationException
							for (MutationReplacement<T> replacement : replacements) {
								existingMutations.set(replacement.index(), replacement.replaceMutation());
								// use MODIFIED_PREVIOUS because the replaced mutation may have already
								// been applied to the builder's incrementally-computed schema — the
								// schema must be rebuilt from scratch to reflect the replacement
								schemaUpdated = updateMutationImpactInternal(schemaUpdated, MutationImpact.MODIFIED_PREVIOUS);
							}
							// clear applied replacements
							replacements.clear();
							// and if the new mutation still applies, append it to the end
							if (examinedMutation != null) {
								existingMutations.add(
									orderedReplacement == null ? examinedMutation : orderedReplacement
								);
								schemaUpdated = updateMutationImpactInternal(schemaUpdated, MutationImpact.ADDED);
							}
						}
					}
				} while (mutationsToExamine != null);
			} else {
				existingMutations.add(newMutation);
				schemaUpdated = updateMutationImpactInternal(schemaUpdated, MutationImpact.ADDED);
			}
		}
		return schemaUpdated;
	}

	/**
	 * Tests whether the mutation at `fromIndex`, or any collected after it, renames the element `newMutation`
	 * addresses - to or from its name. Such a name means the renamed element before the rename and its replacement
	 * after it:
	 *
	 * - the new mutation is appended after all collected ones, so combining it with a mutation before the rename
	 *   would move a statement from one element to the other;
	 * - combining it with the rename itself would swallow the rename - one by one, the new mutation addresses the
	 *   element the rename left the name to, never the renamed one; two renames of one name are therefore never
	 *   merged either, as the second one addresses an element that no longer has the name.
	 *
	 * Statements collected after the last rename still combine with one another: builders accumulate repeated
	 * declarations that way (indexed scopes, for example).
	 *
	 * @param existingMutations the collected mutations
	 * @param fromIndex         the index of the first collected mutation to inspect
	 * @param newMutation       the mutation being added
	 * @param <T>               mutation type parameter required by Java generics constraints
	 * @return true if a rename of the new mutation's element is collected at or after `fromIndex`
	 */
	private static <T extends SchemaMutation> boolean isRenamedSince(
		@Nonnull List<T> existingMutations,
		int fromIndex,
		@Nonnull T newMutation
	) {
		for (final T collectedMutation : existingMutations.subList(fromIndex, existingMutations.size())) {
			if (isRenameOf(collectedMutation, newMutation)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Tests whether `candidate` renames, to or from its name, the element `mutation` addresses. Names are compared
	 * within one kind of element only - an attribute rename does not touch an associated data of the same name - and
	 * a mutation wrapped for a reference is touched by a rename of that reference or by a rename wrapped for the same
	 * reference.
	 *
	 * @param candidate the mutation that may be a rename
	 * @param mutation  the mutation whose element is tested
	 * @return true if `candidate` renames the element of `mutation`
	 */
	private static boolean isRenameOf(@Nonnull SchemaMutation candidate, @Nonnull SchemaMutation mutation) {
		if (candidate instanceof ModifyReferenceAttributeSchemaMutation wrapper) {
			return mutation instanceof ModifyReferenceAttributeSchemaMutation wrapped &&
				wrapper.getName().equals(wrapped.getName()) &&
				isRenameOf(wrapper.getAttributeSchemaMutation(), wrapped.getAttributeSchemaMutation());
		} else if (candidate instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapper) {
			return mutation instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapped &&
				wrapper.getName().equals(wrapped.getName()) &&
				isRenameOf(
					wrapper.getSortableAttributeCompoundSchemaMutation(),
					wrapped.getSortableAttributeCompoundSchemaMutation()
				);
		} else if (candidate instanceof ModifyAttributeSchemaNameMutation rename) {
			return mutation instanceof AttributeSchemaMutation attributeMutation &&
				isEitherName(rename.getName(), rename.getNewName(), attributeMutation.getName());
		} else if (candidate instanceof ModifyReferenceSchemaNameMutation rename) {
			return mutation instanceof ReferenceSchemaMutation referenceMutation &&
				isEitherName(rename.getName(), rename.getNewName(), referenceMutation.getName());
		} else if (candidate instanceof ModifyAssociatedDataSchemaNameMutation rename) {
			return mutation instanceof AssociatedDataSchemaMutation associatedDataMutation &&
				isEitherName(rename.getName(), rename.getNewName(), associatedDataMutation.getName());
		} else if (candidate instanceof ModifySortableAttributeCompoundSchemaNameMutation rename) {
			return mutation instanceof SortableAttributeCompoundSchemaMutation compoundMutation &&
				isEitherName(rename.getName(), rename.getNewName(), compoundMutation.getName());
		} else if (candidate instanceof ModifyEntitySchemaNameMutation rename) {
			return mutation instanceof EntitySchemaMutation && mutation instanceof NamedSchemaMutation entityMutation &&
				isEitherName(rename.getName(), rename.getNewName(), entityMutation.containerName());
		} else {
			return false;
		}
	}

	/**
	 * Tests whether the mutation at `fromIndex`, or any collected after it, must stay on the same side of `newMutation`
	 * as it was collected. A text composition declaration of a reference is valid only while the reference is indexed
	 * with its referenced entity and targets a managed entity, and the builders validate it in the order the mutations
	 * were collected:
	 *
	 * - an index or target change combined with an earlier one would move that earlier change after a declaration
	 *   relying on it;
	 * - a declaration combined with an earlier creation would move ahead of an index or target change it relies on.
	 *
	 * @param existingMutations the collected mutations
	 * @param fromIndex         the index of the first collected mutation to inspect
	 * @param newMutation       the mutation being added
	 * @param <T>               mutation type parameter required by Java generics constraints
	 * @return true if a mutation whose order against `newMutation` matters is collected at or after `fromIndex`
	 */
	private static <T extends SchemaMutation> boolean isOrderedSince(
		@Nonnull List<T> existingMutations,
		int fromIndex,
		@Nonnull T newMutation
	) {
		for (final T collectedMutation : existingMutations.subList(fromIndex, existingMutations.size())) {
			if (isOrderedAgainst(collectedMutation, newMutation)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Tests whether `candidate` and `mutation` address the same reference, one of them declaring its text composition
	 * and the other changing a prerequisite of it - the indexed scopes and components, or the target entity type.
	 *
	 * @param candidate the collected mutation
	 * @param mutation  the mutation being added
	 * @return true if the two mutations must keep their relative order
	 */
	private static boolean isOrderedAgainst(@Nonnull SchemaMutation candidate, @Nonnull SchemaMutation mutation) {
		if (candidate instanceof ReferenceSchemaMutation candidateReference &&
			mutation instanceof ReferenceSchemaMutation referenceMutation &&
			candidateReference.getName().equals(referenceMutation.getName())) {
			return (candidate instanceof SetReferenceSchemaSearchableThroughMutation &&
				isSearchableThroughPrerequisiteChange(mutation)) ||
				(mutation instanceof SetReferenceSchemaSearchableThroughMutation &&
					isSearchableThroughPrerequisiteChange(candidate));
		} else {
			return false;
		}
	}

	/**
	 * Tests whether the mutation changes what a text composition declaration of its reference requires.
	 *
	 * @param mutation the tested mutation
	 * @return true for a change of the indexed scopes and components or of the target entity type
	 */
	private static boolean isSearchableThroughPrerequisiteChange(@Nonnull SchemaMutation mutation) {
		return mutation instanceof SetReferenceSchemaIndexedMutation ||
			mutation instanceof ModifyReferenceSchemaRelatedEntityMutation;
	}

	/**
	 * Returns the statement a combination wants appended when it makes the collected mutation obsolete - the merge of
	 * both mutations.
	 *
	 * @param combinationResult the result of combining the collected mutation with the mutation being added
	 * @param <T>               mutation type parameter required by Java generics constraints
	 * @return the single merged mutation, or null when the combination keeps or rewrites the collected mutation
	 */
	@Nullable
	private static <T extends SchemaMutation> T getMergedStatement(
		@Nonnull MutationCombinationResult<T> combinationResult
	) {
		final T[] current = combinationResult.current();
		return combinationResult.origin() == null && !combinationResult.discarded() &&
			current != null && current.length == 1 ? current[0] : null;
	}

	/**
	 * Tests whether `name` is the old or the new name of a rename that changes the name. A rename to the same name
	 * leaves the name standing for one element.
	 *
	 * @param oldName the name the rename takes away
	 * @param newName the name the rename gives
	 * @param name    the tested name
	 * @return true if the rename changes the name and `name` equals either of them
	 */
	private static boolean isEitherName(@Nonnull String oldName, @Nonnull String newName, @Nonnull String name) {
		return !oldName.equals(newName) && (name.equals(oldName) || name.equals(newName));
	}

	/**
	 * Tests whether the combiner of `mutation` judges it against the element of the same name in the base schema of
	 * the builder: a creation compares its definition with the element a removal took away. Once the pipeline renames
	 * that name, the base schema's element is not the one the mutation addresses.
	 *
	 * An entity edit (`ModifyEntitySchemaMutation`) is deliberately not listed: merging two edits of one entity type
	 * after its last rename is how a catalog builder accumulates repeated declarations, and its nested creations are
	 * judged by the nested pipeline.
	 *
	 * @param mutation the mutation being added
	 * @return true if its combiner consults the base schema for its own element
	 */
	private static boolean isJudgedAgainstBaseSchema(@Nonnull SchemaMutation mutation) {
		if (mutation instanceof ModifyReferenceAttributeSchemaMutation wrapper) {
			return isJudgedAgainstBaseSchema(wrapper.getAttributeSchemaMutation());
		} else if (mutation instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapper) {
			return isJudgedAgainstBaseSchema(wrapper.getSortableAttributeCompoundSchemaMutation());
		} else {
			return mutation instanceof CreateMutation || mutation instanceof CreateReflectedReferenceSchemaMutation;
		}
	}

	/**
	 * Method updates the impact of the mutation on the schema but only if the impact is more significant than
	 * the existing one.
	 *
	 * @param existingImpactLevel the existing impact level
	 * @param newImpactLevel      the new impact level
	 * @return the new impact level if more significant than the existing one, otherwise the existing one
	 */
	@Nonnull
	private static MutationImpact updateMutationImpactInternal(@Nonnull MutationImpact existingImpactLevel, @Nonnull MutationImpact newImpactLevel) {
		if (existingImpactLevel.ordinal() < newImpactLevel.ordinal()) {
			existingImpactLevel = newImpactLevel;
		}
		return existingImpactLevel;
	}

	/**
	 * Sorts mutations in a list so that {@link ModifyReferenceAttributeSchemaMutation} instances
	 * always come last. This ensures that reference schema properties (such as faceted/indexed)
	 * are applied before attribute mutations.
	 *
	 * @param mutations the list of mutations to sort (modified in place)
	 */
	default void sortReferenceAttributeMutationsLast(
		@Nonnull List<LocalEntitySchemaMutation> mutations
	) {
		final Iterator<LocalEntitySchemaMutation> it = mutations.iterator();
		final List<LocalEntitySchemaMutation> movedMutations = new LinkedList<>();
		while (it.hasNext()) {
			final LocalEntitySchemaMutation mutation = it.next();
			if (mutation instanceof ModifyReferenceAttributeSchemaMutation) {
				it.remove();
				movedMutations.add(mutation);
			}
		}
		mutations.addAll(movedMutations);
	}

	/**
	 * This method is quite slow - it has addition factorial complexity O(n!+). For each added mutation we need to
	 * compute combination result with all previous mutations.
	 */
	@Nonnull
	default MutationImpact addMutations(
		@Nonnull CatalogSchemaContract currentCatalogSchema,
		@Nonnull List<LocalCatalogSchemaMutation> existingMutations,
		@Nonnull LocalCatalogSchemaMutation... newMutations
	) {
		return addMutations(
			LocalCatalogSchemaMutation.class,
			(existingMutation, newMutation) -> ((CombinableCatalogSchemaMutation) newMutation)
				.combineWith(currentCatalogSchema, existingMutation),
			existingMutations,
			newMutations
		);
	}

	/**
	 * This method is quite slow - it has addition factorial complexity O(n!+). For each added mutation we need to
	 * compute combination result with all previous mutations.
	 */
	@Nonnull
	default MutationImpact addMutations(
		@Nonnull CatalogSchemaContract currentCatalogSchema,
		@Nonnull EntitySchemaContract currentEntitySchema,
		@Nonnull List<LocalEntitySchemaMutation> existingMutations,
		@Nonnull LocalEntitySchemaMutation... newMutations
	) {
		return addMutations(
			LocalEntitySchemaMutation.class,
			(existingMutation, newMutation) -> ((CombinableLocalEntitySchemaMutation) newMutation)
				.combineWith(currentCatalogSchema, currentEntitySchema, existingMutation),
			existingMutations,
			newMutations
		);
	}

	/**
	 * Method updates the impact of the mutation on the schema but only if the impact is more significant than
	 * the existing one.
	 *
	 * @param existingImpactLevel the existing impact level
	 * @param newImpactLevel      the new impact level
	 * @return the new impact level if more significant than the existing one, otherwise the existing one
	 */
	@Nonnull
	default MutationImpact updateMutationImpact(
		@Nonnull MutationImpact existingImpactLevel,
		@Nonnull MutationImpact newImpactLevel
	) {
		return updateMutationImpactInternal(
			existingImpactLevel,
			newImpactLevel
		);
	}

	/**
	 * Compares each candidate's variants with those of the new schema in the same naming convention. Every schema
	 * the stream yields is compared, so the caller leaves out the schema the new one replaces, if any - otherwise a
	 * schema keeping its own name would conflict with itself.
	 *
	 * @param otherSchemas the other schemas in the same naming namespace, without the one being replaced
	 * @param newSchema the schema whose name variants are being checked
	 * @param conflictException creates the error for the first conflicting schema and variant
	 * @param <T> the type of the other schemas
	 * @throws RuntimeException the exception `conflictException` creates for the first schema with a variant equal
	 * to the new schema's variant in the same naming convention
	 */
	static <T extends NamedSchemaContract> void checkNamesAreUniqueInAllNamingConventions(
		@Nonnull Stream<T> otherSchemas,
		@Nonnull NamedSchemaContract newSchema,
		@Nonnull BiFunction<T, Map.Entry<NamingConvention, String>, ? extends RuntimeException> conflictException
	) {
		otherSchemas.forEach(existing -> {
			for (final Map.Entry<NamingConvention, String> variant : existing.getNameVariants().entrySet()) {
				if (variant.getValue().equals(newSchema.getNameVariant(variant.getKey()))) {
					throw conflictException.apply(existing, variant);
				}
			}
		});
	}

	/**
	 * Checks that an attribute or compound has unique variants across the attributes and compounds of its owner.
	 * A schema of the same kind and the same name is the one being redefined and is skipped. A schema of the other
	 * kind is compared even under the same name, because attributes and compounds share one namespace.
	 *
	 * @param attributeSchemas the attributes of the owner
	 * @param compoundSchemas the compounds of the owner
	 * @param newSchema the attribute or compound being defined
	 * @throws AttributeAlreadyPresentInEntitySchemaException when a naming variant conflicts
	 * @throws IllegalStateException when `newSchema` is neither an attribute nor a sortable attribute compound
	 */
	default void checkNamesAreUniqueInAllNamingConventions(
		@Nonnull Collection<? extends AttributeSchemaContract> attributeSchemas,
		@Nonnull Collection<? extends SortableAttributeCompoundSchemaContract> compoundSchemas,
		@Nonnull NamedSchemaContract newSchema
	) {
		if (newSchema instanceof AttributeSchemaContract attribute) {
			checkNamesAreUniqueInAllNamingConventions(
				attributeSchemas.stream().filter(it -> !it.getName().equals(attribute.getName())),
				attribute,
				(it, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
					it, attribute, variant.getKey(), variant.getValue()
				)
			);
			checkNamesAreUniqueInAllNamingConventions(
				compoundSchemas.stream(), attribute,
				(it, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
					it, attribute, variant.getKey(), variant.getValue()
				)
			);
		} else if (newSchema instanceof SortableAttributeCompoundSchemaContract compound) {
			checkNamesAreUniqueInAllNamingConventions(
				attributeSchemas.stream(), compound,
				(it, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
					it, compound, variant.getKey(), variant.getValue()
				)
			);
			checkNamesAreUniqueInAllNamingConventions(
				compoundSchemas.stream().filter(it -> !it.getName().equals(compound.getName())),
				compound,
				(it, variant) -> new AttributeAlreadyPresentInEntitySchemaException(
					it, compound, variant.getKey(), variant.getValue()
				)
			);
		} else {
			throw new IllegalStateException("Expected an attribute or a sortable attribute compound");
		}
	}

	/**
	 * Method checks whether there is any sortable attribute compound using attribute with particular name and
	 * throws {@link SortableAttributeCompoundSchemaException} if it does.
	 *
	 * @throws SortableAttributeCompoundSchemaException when there is sortable attribute compound using attribute
	 */
	default void checkSortableAttributeCompoundsWithoutAttribute(
		@Nonnull String attributeName,
		@Nonnull Collection<? extends SortableAttributeCompoundSchemaContract> sortableAttributeCompounds
	) {
		final SortableAttributeCompoundSchemaContract conflictingCompounds = sortableAttributeCompounds
			.stream()
			.filter(
				it -> it.getAttributeElements()
					.stream()
					.anyMatch(attr -> attributeName.equals(attr.attributeName()))
			)
			.findFirst()
			.orElse(null);

		Assert.isTrue(
			conflictingCompounds == null,
			() -> new SortableAttributeCompoundSchemaException(
				"The attribute `" + attributeName + "` cannot be removed because there is sortable attribute compound" +
					" relying on it! Please, remove the compound first. ",
				Objects.requireNonNull(conflictingCompounds)
			)
		);
	}

	/**
	 * Method checks whether the sortable attribute is not an array type. It's not possible to sort entities that would
	 * provide multiple values to sort by.
	 */
	default void checkSortableTraits(@Nonnull String attributeName, @Nonnull AttributeSchemaContract attributeSchema) {
		if (attributeSchema.isSortableInAnyScope()) {
			Assert.isTrue(
				!attributeSchema.getType().isArray(),
				() -> new InvalidSchemaMutationException(
					"Attribute " + attributeName + " is marked as sortable and thus cannot be the array of " +
						attributeSchema.getType() + "!"
				)
			);
		}
	}

	/**
	 * Verifies that every compound element exists and meets the requested sort type checks.
	 *
	 * @param compoundSchemaName the name of the compound
	 * @param compoundSchemaContract the compound to validate
	 * @param attributeSchemas the attributes available to the compound
	 * @param checkElementComparability whether to require comparable element types
	 * @throws SortableAttributeCompoundSchemaException when an element is missing or cannot be compared
	 * @throws InvalidSchemaMutationException when an element is an array
	 */
	default void checkSortableTraits(
		@Nonnull String compoundSchemaName,
		@Nonnull SortableAttributeCompoundSchemaContract compoundSchemaContract,
		@Nonnull Map<String, ? extends AttributeSchemaContract> attributeSchemas,
		boolean checkElementComparability
	) {
		for (AttributeElement attributeElement : compoundSchemaContract.getAttributeElements()) {
			final AttributeSchemaContract attributeSchema = attributeSchemas.get(attributeElement.attributeName());
			if (attributeSchema == null) {
				throw new SortableAttributeCompoundSchemaException(
					"Attribute `" + attributeElement.attributeName() + "` the sortable attribute compound" +
						" `" + compoundSchemaName + "` consists of doesn't exist!",
					compoundSchemaContract
				);
			} else {
				Assert.isTrue(
					!attributeSchema.getType().isArray(),
					() -> new InvalidSchemaMutationException(
						"Attribute `" + attributeElement.attributeName() + "` the sortable attribute compound" +
							" `" + compoundSchemaName + "` consists of cannot be the array of " +
							attributeSchema.getType() + "!"
					)
				);
				if (checkElementComparability) {
					SortableAttributeCompoundSchemaValidator.checkElementType(
						compoundSchemaContract, attributeElement.attributeName(), attributeSchema.getType()
					);
				}
			}
		}
	}

	/**
	 * Shared logic for adding a sortable attribute compound to a reference schema.
	 * Used by both {@link ReferenceSchemaBuilder} and {@link ReflectedReferenceSchemaBuilder}
	 * to avoid code duplication.
	 *
	 * @param catalogSchema       the catalog schema
	 * @param entitySchema        the entity schema
	 * @param referenceSchema     the current reference schema (the builder's live view)
	 * @param baseReferenceSchema the base reference schema (for looking up existing compounds)
	 * @param mutations           the mutation list to append to
	 * @param currentDirty        the current mutation impact
	 * @param compoundName        the name of the compound to add
	 * @param attributeElements   the attribute elements of the compound
	 * @param whichIs             optional consumer to further configure the compound
	 * @return the updated mutation impact
	 * @throws AttributeAlreadyPresentInEntitySchemaException when an existing compound is declared with other elements
	 * @throws SortableAttributeCompoundSchemaException when the compound definition fails validation
	 * @throws InvalidSchemaMutationException when a compound element is an array
	 */
	default MutationImpact addSortableAttributeCompoundToReference(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceSchemaContract baseReferenceSchema,
		@Nonnull List<LocalEntitySchemaMutation> mutations,
		@Nonnull MutationImpact currentDirty,
		@Nonnull String compoundName,
		@Nonnull AttributeElement[] attributeElements,
		@Nullable Consumer<SortableAttributeCompoundSchemaBuilder> whichIs
	) {
		final Optional<SortableAttributeCompoundSchemaContract> existingCompound =
			referenceSchema.getSortableAttributeCompound(compoundName);
		final SortableAttributeCompoundSchemaBuilder builder = new SortableAttributeCompoundSchemaBuilder(
			catalogSchema,
			entitySchema,
			referenceSchema,
			baseReferenceSchema.getSortableAttributeCompound(compoundName).orElse(null),
			compoundName,
			Arrays.asList(attributeElements),
			Collections.emptyList(),
			true
		);
		final SortableAttributeCompoundSchemaBuilder schemaBuilder =
			existingCompound
				.map(it -> {
					Assert.isTrue(
						it.getAttributeElements().equals(Arrays.asList(attributeElements)),
						() -> new AttributeAlreadyPresentInEntitySchemaException(
							it, builder.toInstance(), null, compoundName
						)
					);
					return builder;
				})
				.orElse(builder);

		if (whichIs != null) {
			whichIs.accept(schemaBuilder);
		}
		final SortableAttributeCompoundSchemaContract compoundSchema = schemaBuilder.toInstance();
		validateSortableAttributeCompound(
			compoundName, compoundSchema, referenceSchema.getAttributes(),
			referenceSchema.getSortableAttributeCompounds().values(), existingCompound.isEmpty()
		);

		if (existingCompound.map(it -> !it.equals(compoundSchema)).orElse(true)) {
			return updateMutationImpact(
				currentDirty,
				addMutations(
					catalogSchema, entitySchema, mutations,
					schemaBuilder
						.toReferenceMutation(referenceSchema.getName())
						.stream()
						.map(LocalEntitySchemaMutation.class::cast)
						.toArray(LocalEntitySchemaMutation[]::new)
				)
			);
		}
		return currentDirty;
	}

	/**
	 * Shared logic for indexing a reference for a specific {@link ReferenceIndexType} in given scopes.
	 * Used by both {@link ReferenceSchemaBuilder} and {@link ReflectedReferenceSchemaBuilder}
	 * to implement {@code indexedForFilteringInScope} and {@code indexedForFilteringAndPartitioningInScope}.
	 *
	 * This method preserves any existing indexed components configuration by forwarding it
	 * through the mutation. This ensures that calling e.g. {@code indexedForFilteringAndPartitioningInScope}
	 * after {@code indexedWithComponentsInScope} does not lose the previously configured components.
	 *
	 * @param catalogSchema              the catalog schema
	 * @param entitySchema               the entity schema
	 * @param mutations                  the mutation list to append to
	 * @param currentDirty               the current mutation impact
	 * @param referenceName              the name of the reference
	 * @param indexType                  the type of reference index to apply
	 * @param indexedComponentsInScopes  the current indexed components per scope to preserve
	 * @param inScope                    the scopes to apply the index in
	 * @return the updated mutation impact
	 */
	default MutationImpact indexedForTypeInScope(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull List<LocalEntitySchemaMutation> mutations,
		@Nonnull MutationImpact currentDirty,
		@Nonnull String referenceName,
		@Nonnull ReferenceIndexType indexType,
		@Nonnull Map<Scope, Set<ReferenceIndexedComponents>> indexedComponentsInScopes,
		@Nonnull Scope... inScope
	) {
		final ScopedReferenceIndexType[] scopedIndexTypes = Arrays.stream(inScope)
			.map(scope -> new ScopedReferenceIndexType(scope, indexType))
			.toArray(ScopedReferenceIndexType[]::new);

		// build effective index type map for filtering components with NONE scopes
		final EnumMap<Scope, ReferenceIndexType> effectiveTypes = new EnumMap<>(Scope.class);
		for (final ScopedReferenceIndexType sit : scopedIndexTypes) {
			effectiveTypes.put(sit.scope(), sit.indexType());
		}

		// preserve existing indexed components so they are not lost when combining mutations;
		// strip components for scopes being set to NONE, pass null when empty so defaults are applied at mutation time
		final ScopedReferenceIndexedComponents[] scopedComponents;
		if (indexedComponentsInScopes.isEmpty()) {
			scopedComponents = null;
		} else {
			final ScopedReferenceIndexedComponents[] allComponents = indexedComponentsInScopes
				.entrySet()
				.stream()
				.map(
					it -> new ScopedReferenceIndexedComponents(
						it.getKey(),
						it.getValue().toArray(ReferenceIndexedComponents.EMPTY)
					)
				)
				.toArray(ScopedReferenceIndexedComponents[]::new);
			scopedComponents = ReferenceSchema.filterComponentsArrayForNoneScopes(allComponents, effectiveTypes);
		}

		return updateMutationImpact(
			currentDirty,
			addMutations(
				catalogSchema, entitySchema, mutations,
				new SetReferenceSchemaIndexedMutation(
					referenceName, scopedIndexTypes, scopedComponents
				)
			)
		);
	}

	/**
	 * Shared logic for indexing a reference with specific {@link ReferenceIndexedComponents} in a given scope.
	 * Used by both {@link ReferenceSchemaBuilder} and {@link ReflectedReferenceSchemaBuilder}
	 * to implement {@code indexedWithComponentsInScope}.
	 *
	 * If the target scope is not yet indexed (absent or {@link ReferenceIndexType#NONE}), this method
	 * automatically promotes it to {@link ReferenceIndexType#FOR_FILTERING}. This mirrors the pattern
	 * used by {@code facetedInScope()} which also auto-promotes non-indexed scopes to indexed.
	 *
	 * @param catalogSchema              the catalog schema
	 * @param entitySchema               the entity schema
	 * @param mutations                  the mutation list to append to
	 * @param currentDirty               the current mutation impact
	 * @param referenceName              the name of the reference
	 * @param referenceIndexTypeInScopes the current reference index types per scope
	 * @param scope                      the scope to apply the indexed components in
	 * @param components                 the indexed components to set
	 * @return the updated mutation impact
	 */
	default MutationImpact indexedWithComponentsInScope(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull List<LocalEntitySchemaMutation> mutations,
		@Nonnull MutationImpact currentDirty,
		@Nonnull String referenceName,
		@Nonnull Map<Scope, ReferenceIndexType> referenceIndexTypeInScopes,
		@Nonnull Scope scope,
		@Nonnull ReferenceIndexedComponents... components
	) {
		// auto-promote to FOR_FILTERING if the scope is not indexed (mirrors facetedInScope pattern)
		final EnumMap<Scope, ReferenceIndexType> effectiveTypes = referenceIndexTypeInScopes.isEmpty()
			? new EnumMap<>(Scope.class)
			: new EnumMap<>(referenceIndexTypeInScopes);
		final ReferenceIndexType currentType = effectiveTypes.get(scope);
		if (currentType == null || currentType == ReferenceIndexType.NONE) {
			effectiveTypes.put(scope, ReferenceIndexType.FOR_FILTERING);
		}

		return updateMutationImpact(
			currentDirty,
			addMutations(
				catalogSchema, entitySchema, mutations,
				new SetReferenceSchemaIndexedMutation(
					referenceName,
					effectiveTypes
						.entrySet()
						.stream()
						.map(it -> new ScopedReferenceIndexType(it.getKey(), it.getValue()))
						.toArray(ScopedReferenceIndexType[]::new),
					new ScopedReferenceIndexedComponents[]{
						new ScopedReferenceIndexedComponents(scope, components)
					}
				)
			)
		);
	}

	/**
	 * Validates a sortable attribute compound schema against business rules:
	 *
	 * - the compound must contain more than one attribute element
	 * - all attribute names within the compound must be unique
	 * - all referenced attributes must have valid sortable traits
	 * - names must be unique across all naming conventions
	 *
	 * @param compoundName   the name of the sortable attribute compound
	 * @param compoundSchema the compound schema to validate
	 * @param attributes     available attribute schemas (used for sortable trait checks)
	 * @param compounds      existing compound schemas (used for naming uniqueness checks)
	 * @param checkElementComparability whether to require comparable element types
	 * @throws SortableAttributeCompoundSchemaException when the compound definition fails validation
	 * @throws InvalidSchemaMutationException when a compound element is an array
	 */
	default void validateSortableAttributeCompound(
		@Nonnull String compoundName,
		@Nonnull SortableAttributeCompoundSchemaContract compoundSchema,
		@Nonnull Map<String, ? extends AttributeSchemaContract> attributes,
		@Nonnull Collection<? extends SortableAttributeCompoundSchemaContract> compounds,
		boolean checkElementComparability
	) {
		Assert.isTrue(
			compoundSchema.getAttributeElements().size() > 1,
			() -> new SortableAttributeCompoundSchemaException(
				"Sortable attribute compound requires more than one attribute element!",
				compoundSchema
			)
		);
		Assert.isTrue(
			compoundSchema.getAttributeElements().size() ==
				compoundSchema.getAttributeElements()
					.stream()
					.map(AttributeElement::attributeName)
					.distinct()
					.count(),
			() -> new SortableAttributeCompoundSchemaException(
				"Attribute names of elements in sortable attribute compound must be unique!",
				compoundSchema
			)
		);
		checkSortableTraits(compoundName, compoundSchema, attributes, checkElementComparability);
		checkNamesAreUniqueInAllNamingConventions(
			attributes.values(), compounds, compoundSchema
		);
	}

	/**
	 * Enum representing the impact of the mutation on the schema.
	 */
	enum MutationImpact {

		/**
		 * No mutation was added.
		 */
		NO_IMPACT,
		/**
		 * All or some of the mutations were added.
		 */
		ADDED,
		/**
		 * Some mutations might have been added, but already existing mutations were removed or replaced.
		 */
		MODIFIED_PREVIOUS

	}

	/**
	 * Internal record enveloping information for replacing existing mutation in the pipeline with different one.
	 *
	 * @param index           the index where the existing mutation should be exchanged
	 * @param replaceMutation the mutation that should replace the existing mutation
	 */
	record MutationReplacement<T extends SchemaMutation>(
		int index,
		@Nonnull T replaceMutation
	) {
	}

	/**
	 * Record representing the order for changing the existing mutation pipeline with different contents.
	 *
	 * @param discarded if set to TRUE it continues to be combining `current` mutation  with other existing mutations,
	 *                  but finally it discards it and does not append it to the list of mutations
	 * @param origin    represents the new mutation that should be used instead of existing mutation, NULL means that
	 *                  existing mutation should be discarded without any compensation
	 * @param current   represents the new mutation set that should be appended instead the currently added inserted
	 *                  mutation, NULL means that the added mutation should be discarded completely, multiple mutation
	 *                  set means that the current mutation should be dismantled to a pieces of which only a few should
	 *                  be added to the pipeline
	 */
	record MutationCombinationResult<T extends SchemaMutation>(
		boolean discarded,
		@Nullable T origin,
		@Nullable T... current
	) {

		@SafeVarargs
		public MutationCombinationResult(@Nullable T origin, @Nullable T... current) {
			this(false, origin, current == null || current.length == 0 || current[0] == null ? null : current);
		}

	}

}
