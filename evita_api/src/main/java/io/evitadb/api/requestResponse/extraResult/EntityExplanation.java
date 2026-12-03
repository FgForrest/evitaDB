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

package io.evitadb.api.requestResponse.extraResult;

import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;

/**
 * Diagnostic record for the primary keys named in a query.
 *
 * @param entities explanations in ascending primary-key order
 */
public record EntityExplanation(@Nonnull List<ExplainedEntity> entities) implements Serializable {

	/**
	 * Freezes the list of explanations.
	 *
	 * @param entities explanations in ascending primary-key order
	 */
	public EntityExplanation {
		entities = List.copyOf(entities);
	}

	/**
	 * Prints one line per key with its diagnostic state and available details.
	 *
	 * @return the explanations in primary-key order, each terminated by a newline
	 */
	@Nonnull
	@Override
	public String toString() {
		final StringBuilder result = new StringBuilder(80 * this.entities.size());
		for (final ExplainedEntity entity : this.entities) {
			result.append('#').append(entity.primaryKey()).append(' ').append(entity.state());
			if (entity.scope() != null) {
				result.append(" · scope ").append(entity.scope());
			}
			if (entity.position() != null) {
				result.append(" · position ").append(entity.position());
			}
			if (entity.state() == EntityState.IN_RESULT_OFF_PAGE) {
				result.append(" · rank not assessed");
			}
			for (final ExcludingConstraint exclusion : entity.excludedBy()) {
				result.append(" · ").append(exclusion.path()).append(": ")
					.append(exclusion.constraint().replace("\r", "\\r").replace("\n", "\\n"));
			}
			result.append('\n');
		}
		return result.toString();
	}

	/**
	 * One key's status with details available at the step that determined it.
	 *
	 * @param primaryKey key requested by the query
	 * @param state outcome of the diagnostic checks
	 * @param scope scope in which the entity exists, null when the entity is absent
	 * @param position one-based position in the entire result, null when the key is outside the returned page
	 * @param excludedBy excluding filter constraints in filter order, empty when none are identified
	 */
	public record ExplainedEntity(
		int primaryKey,
		@Nonnull EntityState state,
		@Nullable Scope scope,
		@Nullable Integer position,
		@Nonnull List<ExcludingConstraint> excludedBy
	) implements Serializable {
		/**
		 * Freezes the excluding constraints for this key.
		 *
		 * @param primaryKey key requested by the query
		 * @param state outcome of the diagnostic checks
		 * @param scope scope in which the entity exists, null when the entity is absent
		 * @param position one-based position in the entire result, null when the key is outside the returned page
		 * @param excludedBy excluding filter constraints in filter order, empty when none are identified
		 */
		public ExplainedEntity {
			excludedBy = List.copyOf(excludedBy);
		}
	}

	/** Outcomes of the existence, locale, filter and page checks for one key. */
	public enum EntityState {
		/** No global index of the collection contains the key. */
		PRIMARY_KEY_ABSENT,
		/** The key exists in a scope outside those requested. */
		NOT_IN_SCOPE,
		/** The key exists in a queried scope, the filter did not match it, and it has no values in the query locale. */
		NO_VALUES_IN_LOCALE,
		/** The filter excluded the key. */
		EXCLUDED_BY_FILTER,
		/** The key appears on the returned page. */
		ON_PAGE,
		/** The key matched and is outside the returned page. Its rank is not assessed. */
		IN_RESULT_OFF_PAGE,
		/** The diagnostic filter and executed filter disagree on whether the key matched. */
		FILTER_RESULT_MISMATCH
	}

	/**
	 * A filter leaf responsible for excluding the key, or the matching argument of a failing negation.
	 *
	 * @param path position from the root of the filter, with ordinals for siblings of the same name
	 * @param constraint EvitaQL text at that position
	 */
	public record ExcludingConstraint(@Nonnull String path, @Nonnull String constraint) implements Serializable {
	}
}
