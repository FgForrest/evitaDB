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

package io.evitadb.externalApi.api.catalog.dataApi.builder.constraint;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.descriptor.ConstraintType;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.DataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.DataLocatorWithReference;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.EntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ExternalEntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ManagedEntityTypePointer;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Xxh3;
import lombok.Data;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Ancestor for keys representing cacheable elements in a constraint tree.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@Data
public abstract class CacheableElementKey {

	/**
	 * Defines for which constraint this object is relevant.
	 */
	@Nonnull
	protected final ConstraintType containerType;
	/**
	 * Data locator used in the built container.
	 */
	@Nonnull
	protected final DataLocator dataLocator;

	/**
	 * Creates hash ultimately identifying this key. Two keys that are equal generates same hash.
	 */
	@Nonnull
	public abstract String toHash();

	/**
	 * Hashes the constraint type that owns this key.
	 *
	 * @return the XXH3 hash of the constraint type's name
	 */
	protected long hashContainerType() {
		return Xxh3.hashChars(getContainerType().name());
	}

	/**
	 * Hashes the locator implementation and its entity and reference information.
	 *
	 * @return the XXH3 hash of the locator's key components
	 */
	protected long hashDataLocator() {
		final long dataLocatorNameHash = Xxh3.hashChars(getDataLocator().getClass().getName());
		final long entityTypePointerHash = hashEntityTypePointer();
		if (getDataLocator() instanceof final DataLocatorWithReference reference) {
			return Xxh3.hashLongs(
				dataLocatorNameHash,
				entityTypePointerHash,
				Xxh3.hashChars(Optional.ofNullable(reference.referenceName()).orElse(""))
			);
		}
		return Xxh3.hashLongs(dataLocatorNameHash, entityTypePointerHash);
	}

	/**
	 * Hashes the entity name and adds a discriminator for an external entity.
	 *
	 * @return the hash that identifies the entity type and whether it is managed here
	 */
	protected long hashEntityTypePointer() {
		final EntityTypePointer pointer = getDataLocator().entityTypePointer();
		final long entityTypeHash = Xxh3.hashChars(pointer.entityType());
		return switch (pointer) {
			case ManagedEntityTypePointer ignored -> entityTypeHash;
			case ExternalEntityTypePointer ignored ->
				Xxh3.hashLongs(entityTypeHash, Xxh3.hashChars(NonManagedEntityTypeHashFlag.EXTERNAL.name()));
			default -> throw new ExternalApiInternalError(
				"Unsupported entity type pointer '" + pointer.getClass().getName() + "'"
			);
		};
	}

	/**
	 * Hashes the base constraint type and the three policy sets.
	 *
	 * @param predicate the constraint policy whose component names are hashed
	 * @return the XXH3 hash of the predicate's key components
	 */
	protected long hashAllowedConstraintPredicate(@Nonnull AllowedConstraintPredicate predicate) {
		return Xxh3.hashLongs(new long[] {
			Xxh3.hashChars(predicate.getBaseConstraintType().getSimpleName()),
			Xxh3.hashLongs(hashConstraintNames(predicate.getLocallyAllowedConstraints(), Xxh3::hashChars)),
			Xxh3.hashLongs(hashConstraintNames(predicate.getGloballyAllowedConstraints(), Xxh3::hashChars)),
			Xxh3.hashLongs(hashConstraintNames(predicate.getForbiddenConstraints(), Xxh3::hashChars))
		});
	}

	/**
	 * Hashes the constraint type with a caller-provided function.
	 *
	 * @param hashFunction the legacy hash function to apply to the constraint type name
	 * @return the hash identifying the constraint type
	 * @deprecated Use {@link #hashContainerType()}.
	 *             Override that overload to customize the built-in keys.
	 */
	@Deprecated(since = "2027.1")
	protected long hashContainerType(@Nonnull LongHashFunction hashFunction) {
		return hashFunction.hashChars(getContainerType().name());
	}

	/**
	 * Hashes the locator with a caller-provided function.
	 *
	 * @param hashFunction the legacy hash function used for text and composite keys
	 * @return the hash identifying the locator and entity type information
	 * @deprecated Use {@link #hashDataLocator()}.
	 *             Override that overload to customize the built-in keys.
	 */
	@Deprecated(since = "2027.1")
	protected long hashDataLocator(@Nonnull LongHashFunction hashFunction) {
		final long dataLocatorNameHash = hashFunction.hashChars(getDataLocator().getClass().getName());
		final long entityTypePointerHash = hashEntityTypePointer(hashFunction);
		final long dataLocatorHash;
		if (getDataLocator() instanceof final DataLocatorWithReference dataLocatorWithReference) {
			dataLocatorHash = hashFunction.hashLongs(new long[] {
				dataLocatorNameHash,
				entityTypePointerHash,
				hashFunction.hashChars(
					Optional.ofNullable(dataLocatorWithReference.referenceName())
						.orElse("")
				)
			});
		} else {
			dataLocatorHash = hashFunction.hashLongs(new long[] { dataLocatorNameHash, entityTypePointerHash });
		}
		return dataLocatorHash;
	}

	/**
	 * Hashes the entity pointer with a caller-provided function.
	 *
	 * @param hashFunction the legacy hash function used for text and composite keys
	 * @return the hash identifying the entity type and its managed or external status
	 * @deprecated Use {@link #hashEntityTypePointer()}.
	 *             Override that overload to customize the built-in keys.
	 */
	@Deprecated(since = "2027.1")
	protected long hashEntityTypePointer(@Nonnull LongHashFunction hashFunction) {
		final EntityTypePointer entityTypePointer = getDataLocator().entityTypePointer();

		final long entityTypeHash = hashFunction.hashChars(entityTypePointer.entityType());
		if (entityTypePointer instanceof ManagedEntityTypePointer) {
			return entityTypeHash;
		} else if (entityTypePointer instanceof ExternalEntityTypePointer) {
			return hashFunction.hashLongs(new long[] {
				entityTypeHash,
				hashFunction.hashChars(NonManagedEntityTypeHashFlag.EXTERNAL.name())
			});
		} else {
			throw new ExternalApiInternalError("Unsupported entity type pointer '" + entityTypePointer.getClass().getName() + "'");
		}
	}

	/**
	 * Hashes the constraint policy with a caller-provided function.
	 *
	 * @param hashFunction the legacy hash function used for text and composite keys
	 * @param allowedConstraintPredicate the policy whose component names are hashed
	 * @return the hash identifying the base constraint type and policy sets
	 * @deprecated Use {@link #hashAllowedConstraintPredicate(AllowedConstraintPredicate)}.
	 *             Override that overload to customize the built-in keys.
	 */
	@Deprecated(since = "2027.1")
	protected long hashAllowedConstraintPredicate(@Nonnull LongHashFunction hashFunction,
	                                              @Nonnull AllowedConstraintPredicate allowedConstraintPredicate) {
		return hashFunction.hashLongs(new long[] {
			hashFunction.hashChars(allowedConstraintPredicate.getBaseConstraintType().getSimpleName()),
			hashFunction.hashLongs(
				hashConstraintNames(allowedConstraintPredicate.getLocallyAllowedConstraints(), hashFunction::hashChars)
			),
			hashFunction.hashLongs(
				hashConstraintNames(allowedConstraintPredicate.getGloballyAllowedConstraints(), hashFunction::hashChars)
			),
			hashFunction.hashLongs(
				hashConstraintNames(allowedConstraintPredicate.getForbiddenConstraints(), hashFunction::hashChars)
			)
		});
	}

	/**
	 * Preserves each constraint set's stable ordering by class simple name.
	 *
	 * @param constraintSet the constraint classes whose simple names contribute to the key
	 * @param hashName the function used to hash each name
	 * @return the hashes of the names in lexicographic order
	 */
	private static long[] hashConstraintNames(
		@Nonnull Set<Class<? extends Constraint<?>>> constraintSet,
		@Nonnull ToLongFunction<String> hashName
	) {
		if (constraintSet.isEmpty()) {
			return ArrayUtils.EMPTY_LONG_ARRAY;
		}
		final String[] names = new String[constraintSet.size()];
		int index = 0;
		for (final Class<?> constraint : constraintSet) {
			names[index++] = constraint.getSimpleName();
		}
		Arrays.sort(names);
		final long[] hashes = new long[names.length];
		for (int i = 0; i < names.length; i++) {
			hashes[i] = hashName.applyAsLong(names[i]);
		}
		return hashes;
	}

	private enum NonManagedEntityTypeHashFlag {
		EXTERNAL
	}
}
