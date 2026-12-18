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

package io.evitadb.api.query.require;

import io.evitadb.api.query.GenericConstraint;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.descriptor.ConstraintDomain;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.descriptor.annotation.Creator;
import io.evitadb.exception.EvitaInvalidUsageException;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;

import static io.evitadb.api.query.ConstraintArguments.withoutNullValues;

/**
 * Asks {@link QueryTelemetry} to explain what happened to the entities with the supplied primary keys.
 * The record describes each key's existence, filter outcome and placement. The query result stays the same.
 * This constraint takes effect as a direct child of `queryTelemetry`. Elsewhere it is accepted and ignored.
 *
 * A query naming keys must resolve its collection, from `collection(...)` in the header or, in the Java APIs, from
 * the entity type of the requested result class; a catalog-wide query naming keys is refused. At most
 * {@link #MAX_DISTINCT_PRIMARY_KEYS} distinct keys are accepted, and repeated keys do not count against the limit.
 *
 * ```evitaql
 * queryTelemetry(explainMissingPrimaryKeys(10, -5, 0))
 * ```
 */
@ConstraintDefinition(
	name = "explainMissingPrimaryKeys",
	shortDescription = "Adds an explanation of the requested primary keys to query telemetry.",
	userDocsLink = "/documentation/query/requirements/telemetry#explaining-a-missing-entity",
	supportedIn = ConstraintDomain.QUERY_TELEMETRY
)
public class QueryTelemetryExplainMissingPrimaryKeys extends AbstractRequireConstraintLeaf
	implements QueryTelemetryRequireConstraint, GenericConstraint<RequireConstraint> {

	/**
	 * Maximum number of distinct keys per request. Each key is explained in depth, including loading and
	 * re-analyzing the entity's stored values when those diagnostics are available.
	 */
	public static final int MAX_DISTINCT_PRIMARY_KEYS = 20;
	/** Java serialization identifier for the explained primary keys requirement. */
	@Serial private static final long serialVersionUID = 1L;

	/**
	 * Creates the request with its keys in the supplied order, including repeated keys.
	 *
	 * @param primaryKeys signed primary keys to explain, with null items omitted
	 * @throws EvitaInvalidUsageException when the number of distinct keys exceeds the limit
	 */
	@Creator
	public QueryTelemetryExplainMissingPrimaryKeys(@Nonnull Integer... primaryKeys) {
		super("explainMissingPrimaryKeys", withoutNullValues(primaryKeys.clone()));
		validatePrimaryKeyLimit(getArguments());
	}

	/**
	 * Checks the distinct-key limit for constructed and deserialized constraints.
	 *
	 * @param arguments primary key arguments, including duplicates
	 * @throws EvitaInvalidUsageException when the number of distinct keys exceeds the limit
	 */
	private static void validatePrimaryKeyLimit(@Nonnull Serializable[] arguments) {
		if (arguments.length > MAX_DISTINCT_PRIMARY_KEYS) {
			final long distinctCount = Arrays.stream(arguments).distinct().count();
			if (distinctCount > MAX_DISTINCT_PRIMARY_KEYS) {
				throw new EvitaInvalidUsageException(
					"`explainMissingPrimaryKeys` accepts at most " + MAX_DISTINCT_PRIMARY_KEYS +
						" distinct primary keys, but received " + distinctCount + "."
				);
			}
		}
	}

	/**
	 * Returns the keys in the order written, including duplicates.
	 *
	 * @return a copy of the signed primary keys
	 */
	@Nonnull
	public int[] getPrimaryKeys() {
		final Serializable[] arguments = getArguments();
		final int[] primaryKeys = new int[arguments.length];
		for (int i = 0; i < arguments.length; i++) {
			primaryKeys[i] = (Integer) arguments[i];
		}
		return primaryKeys;
	}

	/**
	 * Checks whether the request names at least one key.
	 *
	 * @return true when there is a key to explain
	 */
	@Override
	public boolean isApplicable() {
		return getArguments().length > 0;
	}

	/**
	 * Recreates the request with replacement primary keys.
	 *
	 * @param newArguments replacement integer keys
	 * @return a request with the replacement keys in order
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		return new QueryTelemetryExplainMissingPrimaryKeys(
			Arrays.copyOf(newArguments, newArguments.length, Integer[].class)
		);
	}

	/**
	 * Restores the constraint and validates the types and distinct count of its keys.
	 *
	 * @param input native Java serialization stream
	 * @throws IOException if the stream cannot be read, contains invalid keys or exceeds the distinct-key limit
	 * @throws ClassNotFoundException if the stream refers to an unavailable class
	 */
	@Serial
	private void readObject(@Nonnull ObjectInputStream input) throws IOException, ClassNotFoundException {
		input.defaultReadObject();
		final Serializable[] arguments = getArguments();
		if (arguments == null || !Arrays.stream(arguments).allMatch(Integer.class::isInstance)) {
			throw new InvalidObjectException("`explainMissingPrimaryKeys` requires non-null Integer primary keys.");
		}
		try {
			validatePrimaryKeyLimit(arguments);
		} catch (EvitaInvalidUsageException exception) {
			final InvalidObjectException invalidObject = new InvalidObjectException(exception.getMessage());
			invalidObject.initCause(exception);
			throw invalidObject;
		}
	}
}
