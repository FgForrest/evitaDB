/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.api.requestResponse.data.structure;


import io.evitadb.annotation.Internal;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.schema.dto.RepresentativeAttributeDefinition;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.StringUtils;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Set;

import static io.evitadb.utils.StringUtils.serializableArrayToString;

/**
 * Compound key that identifies a specific reference by its {@link ReferenceKey} together with a
 * fixed-size, ordered set of representative attribute values.
 *
 * The representative attribute values serve two purposes:
 * - they provide a stable, domain-specific tie-breaker when multiple references share the same
 *   {@link #referenceName()} and {@link #primaryKey()}, and
 * - they allow creation of a deterministic, total (or domain-constrained) ordering.
 *
 * Equality and hashing are based on:
 * - the {@link ReferenceKey} compared via {@link ReferenceKey#equalsInGeneral}, and
 * - deep equality of the {@link #representativeAttributeValues()} array, so array-valued attributes with equal
 *   contents are equal.
 *
 * Natural ordering implemented by {@link #compareTo(RepresentativeReferenceKey)} sorts by
 * {@link #referenceName()}, then {@link #primaryKey()}, and finally lexicographically by the
 * representative attribute values. The natural ordering expects both compared keys to carry the same
 * number of representative values and throws an exception when they do not. If you need a more
 * permissive ordering that handles different array lengths, use {@link #GENERIC_COMPARATOR} instead. Neither of
 * them tells apart representative values that compare equal without being equal (`BigDecimal` 1.0 and 1.00) - the
 * query engine's reference ordering, which must order every two different keys the same way wherever it meets them,
 * uses the internal {@link #STRICT_COMPARATOR} for that.
 *
 * This record is immutable and safe to use as a key in maps or elements of sets.
 *
 * Note: unless the {@link ReferenceKey} is an "unknown" reference, the constructor creates a new
 * {@link ReferenceKey} instance from the pair (referenceName, primaryKey) to normalize any extra
 * flags the original instance might carry. This guarantees consistent equality and hashing semantics.
 *
 * Representative attribute values retain their raw spelling for reference identity. String attribute index-key
 * normalization does not apply to this identity or the virtual partition tuple dictionary.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
public record RepresentativeReferenceKey(
	@Nonnull ReferenceKey referenceKey,
	@Nonnull Serializable[] representativeAttributeValues
) implements Serializable, Comparable<RepresentativeReferenceKey> {
	/**
	 * Comparator that provides a permissive total ordering: it sorts by reference name, then primary
	 * key, and finally lexicographically by the representative attribute values using
	 * {@link ArrayUtils#compare(Object[], Object[])}. Unlike {@link #compareTo(RepresentativeReferenceKey)},
	 * it does not require the arrays to have the same length.
	 */
	public static final Comparator<RepresentativeReferenceKey> GENERIC_COMPARATOR = new GenericReferenceKeyComparator();
	/**
	 * Comparator refining {@link #GENERIC_COMPARATOR} so that it tells apart keys whose representative attribute values
	 * compare equal without being equal - `BigDecimal` 1.0 and 1.00 are two different keys, yet the generic order ranks
	 * them as equal. Such keys are ordered by the values themselves (see
	 * {@link #compareRepresentativeValuesStrictly(Serializable[], Serializable[])}), so the order of two keys never
	 * depends on which of them was met first, and two orderings of the same keys line them up the same way.
	 * This engine ordering detail is an internal contract and may change without notice to client code.
	 */
	@Internal(
		"order keys by `GENERIC_COMPARATOR` or their natural order - the strict order is internal to the reference " +
			"ordering of the query engine"
	)
	public static final Comparator<RepresentativeReferenceKey> STRICT_COMPARATOR = new StrictReferenceKeyComparator();

	/**
	 * Verifies that living references to a common target have distinct representative values in the final state.
	 *
	 * @param references references of one owner with the same duplicate-allowing schema
	 * @param definition definition of representative attributes for the references
	 * @throws InvalidMutationException when two references to the same target have equal representative keys
	 */
	static void verifyDistinct(
		@Nonnull Collection<? extends ReferenceContract> references,
		@Nonnull RepresentativeAttributeDefinition definition
	) {
		if (references.size() < 2) {
			return;
		}
		final Set<RepresentativeReferenceKey> keys = CollectionUtils.createHashSet(references.size());
		for (final ReferenceContract reference : references) {
			if (reference.exists()) {
				final RepresentativeReferenceKey key = new RepresentativeReferenceKey(
					reference.getReferenceKey(), definition.getRepresentativeValues(reference)
				);
				if (!keys.add(key)) {
					throw new InvalidMutationException(
						"Reference `" + key.referenceName() + "` to target " + key.primaryKey() +
							" has indistinguishable duplicates with representative attributes " +
							Arrays.deepToString(key.representativeAttributeValues()) + "."
					);
				}
			}
		}
	}

	/**
	 * Creates a key for the provided {@link ReferenceKey} with no representative attribute values.
	 *
	 * This is a convenience constructor equivalent to passing an empty array to the other
	 * constructor. If the supplied reference is not marked as unknown, it is normalized to a new
	 * {@link ReferenceKey} containing only the pair (referenceName, primaryKey).
	 *
	 * @param referenceKey the reference identifier; must not be null
	 */
	public RepresentativeReferenceKey(
		@Nonnull ReferenceKey referenceKey
	) {
		this(
			referenceKey,
            ArrayUtils.EMPTY_SERIALIZABLE_ARRAY
		);
	}

	/**
	 * Creates a key for the provided {@link ReferenceKey} and a fixed-size array of representative
	 * attribute values.
	 *
	 * Unless the reference is unknown, a new {@link ReferenceKey} is created from
	 * (referenceName, primaryKey) to normalize any additional state the original instance might have.
	 * This normalization ensures stable equality and hashing.
	 *
	 * The representative attribute values are used as a lexicographical tie-breaker in comparisons.
	 * All compared instances are expected to carry the same number of values when using
	 * {@link #compareTo(RepresentativeReferenceKey)}.
	 *
	 * @param referenceKey the reference identifier; must not be null
	 * @param representativeAttributeValues the ordered attribute values used for comparison; must not be null
	 */
	public RepresentativeReferenceKey(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Serializable[] representativeAttributeValues
	) {
		this.referenceKey = referenceKey.isUnknownReference() ?
				referenceKey : new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey());
		this.representativeAttributeValues = representativeAttributeValues;
	}

	/**
	 * Returns the name of the referenced entity type.
	 *
	 * @return non-null reference name
	 */
	@Nonnull
	public String referenceName() {
		return this.referenceKey.referenceName();
	}

	/**
	 * Returns the primary key of the referenced entity.
	 *
	 * @return primary key value
	 */
	public int primaryKey() {
		return this.referenceKey.primaryKey();
	}

	/**
	 * Creates a new key with the same reference name and representative attribute values but
	 * with a different primary key. Useful for deriving a group-level key from an entity-level
	 * key by substituting the entity primary key with the group primary key.
	 *
	 * @param newPrimaryKey the primary key to substitute
	 * @return a new instance with the substituted primary key
	 */
	@Nonnull
	public RepresentativeReferenceKey withPrimaryKey(int newPrimaryKey) {
		return new RepresentativeReferenceKey(
			new ReferenceKey(this.referenceName(), newPrimaryKey),
			this.representativeAttributeValues
		);
	}

	/**
	 * Natural ordering comparator.
	 *
	 * Sorts by:
	 * 1) reference name,
	 * 2) primary key,
	 * 3) lexicographically by representative attribute values.
	 *
	 * Both compared instances must contain the same number of representative attribute values. When the
	 * lengths differ, a {@link GenericEvitaInternalError} is thrown to signal a misuse in the calling
	 * code. If you need a more permissive comparator that tolerates different lengths, use
	 * {@link #GENERIC_COMPARATOR}.
	 *
	 * @param thatDis the other key to compare with; must not be null
	 * @return negative if this comes before the other key, zero if equal, positive if after
	 */
	@Override
	public int compareTo(@Nonnull RepresentativeReferenceKey thatDis) {
		final int nameComparison = this.referenceName().compareTo(thatDis.referenceName());
		if (nameComparison == 0) {
			final int pkComparison = Integer.compare(this.primaryKey(), thatDis.primaryKey());
			if (pkComparison == 0) {
				final Serializable[] thisRepAV = this.representativeAttributeValues;
				final Serializable[] thatRepAV = thatDis.representativeAttributeValues;
				if (thisRepAV.length != thatRepAV.length) {
					throw new GenericEvitaInternalError(
						"Incomparable representative attribute values: " +
							"this=" + serializableArrayToString(thisRepAV) + ", that=" + serializableArrayToString(thatRepAV)
					);
				} else {
					for (int i = 0; i < thisRepAV.length; i++) {
						final Serializable thisVal = thisRepAV[i];
						final Serializable thatVal = thatRepAV[i];
						// null-first ordering: null sorts before any non-null value
						if (thisVal == null && thatVal == null) {
							continue;
						} else if (thisVal == null) {
							return -1;
						} else if (thatVal == null) {
							return 1;
						}
						@SuppressWarnings("rawtypes") final Comparable thisAV = (Comparable) thisVal;
						@SuppressWarnings("unchecked") final int avComparison = thisAV.compareTo(thatVal);
						if (avComparison != 0) {
							return avComparison;
						}
					}
					return 0;
				}
			} else {
				return pkComparison;
			}
		} else {
			return nameComparison;
		}
	}

	/**
	 * Compares two arrays of representative attribute values in the order of {@link #STRICT_COMPARATOR}: first
	 * lexicographically, as {@link ArrayUtils#compare(Object[], Object[])} does (`null` values first, a shorter array
	 * before its extension), and when that ranks the arrays as equal although they are not, by the first pair of values
	 * that compare equal without being equal - a `BigDecimal` by its scale (1.0 before 1.00), any other value by its
	 * string form. That order means nothing on its own and need not: it only has to be deterministic, and both
	 * execution routes break the tie through this one method, so they agree on it.
	 *
	 * The tie-break is reached only by such values, so arrays the lexicographic order tells apart and equal arrays cost
	 * no more than the lexicographic comparison plus one `equals` per value, and allocate nothing.
	 *
	 * @param values      the first array of representative attribute values
	 * @param otherValues the second array of representative attribute values
	 * @return negative when the first array goes first, positive when the second one does, zero when the arrays are
	 * equal or not even the string forms of their values tell them apart
	 */
	@Internal(
		"compare whole keys by `GENERIC_COMPARATOR` or their natural order - the strict order is internal to the " +
			"reference ordering of the query engine"
	)
	public static int compareRepresentativeValuesStrictly(
		@Nonnull Serializable[] values,
		@Nonnull Serializable[] otherValues
	) {
		final int comparison = ArrayUtils.compare(values, otherValues);
		if (comparison != 0) {
			return comparison;
		}
		// the arrays are of the same length and their values compare equal pair by pair, `null` only to `null`
		for (int i = 0; i < values.length; i++) {
			final Serializable value = values[i];
			final Serializable otherValue = otherValues[i];
			if (value != null && !value.equals(otherValue)) {
				final int tieBreak =
					value instanceof BigDecimal decimal && otherValue instanceof BigDecimal otherDecimal ?
						Integer.compare(decimal.scale(), otherDecimal.scale()) :
						String.valueOf(value).compareTo(String.valueOf(otherValue));
				if (tieBreak != 0) {
					return tieBreak;
				}
			}
		}
		return 0;
	}

	/**
	 * Compares this key to another object for equality.
	 *
	 * Two keys are equal when their {@link ReferenceKey}s are equal according to
	 * {@link ReferenceKey#equalsInGeneral} and their representative attribute value arrays are equal
	 * element by element, including the contents of any array-valued attributes.
	 *
	 * @param o the object to compare to
	 * @return true when equal, false otherwise
	 */
	@Override
	public boolean equals(@Nullable Object o) {
		if (!(o instanceof final RepresentativeReferenceKey that)) return false;

		return this.referenceKey.equalsInGeneral(that.referenceKey) &&
			Arrays.deepEquals(this.representativeAttributeValues, that.representativeAttributeValues);
	}

	/**
	 * Computes a hash code consistent with {@link #equals(Object)}.
	 *
	 * The hash is derived from the normalized {@link ReferenceKey} and the contents of the
	 * representative attribute values, including any array-valued attributes.
	 *
	 * @return hash code value
	 */
	@Override
	public int hashCode() {
		int result = this.referenceKey.hashCode();
		result = 31 * result + Arrays.deepHashCode(this.representativeAttributeValues);
		return result;
	}

	/**
	 * Returns a human-readable representation in the form:
	 * referenceKey: [value1, value2, ...]
	 *
	 * Intended to aid debugging and logs.
	 *
	 * @return non-null string representation
	 */
	@Nonnull
	@Override
	public String toString() {
		return this.referenceKey + ": [" + StringUtils.serializableArrayToString(this.representativeAttributeValues) + "]";
	}

	/**
	 * Comparator implementation for comparing instances of {@link RepresentativeReferenceKey}.
	 * This comparator first compares by the {@link ReferenceKey#referenceName()} in natural order.
	 * If the reference names are equal, it then compares by the {@link ReferenceKey#primaryKey()}.
	 * When both match, it compares the {@link #representativeAttributeValues()} lexicographically.
	 * Implements {@link Serializable} to allow usage in serialization contexts.
	 */
	@NoArgsConstructor(access = AccessLevel.PRIVATE)
	public static class GenericReferenceKeyComparator implements Comparator<RepresentativeReferenceKey>, Serializable {
		@Serial private static final long serialVersionUID = -8844802046787394781L;

		@Override
		public int compare(RepresentativeReferenceKey o1, RepresentativeReferenceKey o2) {
			final int primaryComparison = o1.referenceName().compareTo(o2.referenceName());
			if (primaryComparison == 0) {
				final int secondComparison = Integer.compare(o1.primaryKey(), o2.primaryKey());
				if (secondComparison == 0) {
					final Serializable[] rav1 = o1.representativeAttributeValues();
					final Serializable[] rav2 = o2.representativeAttributeValues();
					return ArrayUtils.compare(rav1, rav2);
				}
				return secondComparison;
			} else {
				return primaryComparison;
			}
		}

	}

	/**
	 * Comparator implementation of {@link #STRICT_COMPARATOR}: compares by the {@link ReferenceKey#referenceName()} in
	 * natural order, then by the {@link ReferenceKey#primaryKey()} and finally by the
	 * {@link #representativeAttributeValues()} in the order of
	 * {@link #compareRepresentativeValuesStrictly(Serializable[], Serializable[])}.
	 * Implements {@link Serializable} to allow usage in serialization contexts.
	 */
	@Internal(
		"order keys by `GENERIC_COMPARATOR` or their natural order - the strict order is internal to the reference " +
			"ordering of the query engine"
	)
	@NoArgsConstructor(access = AccessLevel.PRIVATE)
	public static class StrictReferenceKeyComparator implements Comparator<RepresentativeReferenceKey>, Serializable {
		@Serial private static final long serialVersionUID = -5538878296073886621L;

		@Override
		public int compare(RepresentativeReferenceKey o1, RepresentativeReferenceKey o2) {
			final int nameComparison = o1.referenceName().compareTo(o2.referenceName());
			if (nameComparison != 0) {
				return nameComparison;
			}
			final int pkComparison = Integer.compare(o1.primaryKey(), o2.primaryKey());
			if (pkComparison != 0) {
				return pkComparison;
			}
			return compareRepresentativeValuesStrictly(
				o1.representativeAttributeValues(), o2.representativeAttributeValues()
			);
		}

	}

}
