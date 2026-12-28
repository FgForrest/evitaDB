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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Evidence for one named key and one planned relevance ordering. `NOT_REACHED` and `NO_TEXT_SOURCE` come from
 * the ordering status. When scoring ran, `!candidate && inInput` indicates scope exclusion. A missing input
 * key can be attributed to `takenBy`, another earlier sorter, the segment's predicate or absence from the
 * result, subject to the window caveat below. `candidate && composite == 0 && handedOn()` identifies an
 * unscored candidate passed to the next sorter. A non-null local rank means the key scored, and its position
 * is available when it was placed.
 *
 * @param primaryKey key named for explanation
 * @param ordering query id of the planned ordering
 * @param segment ordinal of the enclosing segment, null at the top level
 * @param status ordering's outcome in this execution
 * @param invocation captured ordering invocation, null exactly when the status is `NOT_REACHED` or `NO_TEXT_SOURCE`
 * @param inInput whether the sorter received the key, always false when the ordering did not run. Under
 *                `NO_WINDOW`, an earlier embedded sorter may have filled the segment window and handed on an
 *                empty input. In that case, false does not establish that the key was consumed.
 * @param candidate whether the key belonged to the input scored after scope restriction
 * @param composite combined unsigned score, zero when the key was not a candidate or scored nothing
 * @param localRank one-based rank among the invocation's nonzero candidates, with equal composites ordered by
 *                  ascending signed primary key, null exactly when the composite is zero
 * @param takenBy ordinal of the numbered segment that took the key before this ordering ran, if any. For an
 *                unreached ordering, the segment that took the key during execution, excluding its own segment.
 *                Always null for an ordering without a text source.
 */
public record NamedKeyRanking(
	int primaryKey, int ordering, @Nullable Integer segment, @Nonnull OrderingStatus status,
	@Nullable OrderingInvocation invocation, boolean inInput, boolean candidate, long composite,
	@Nullable Integer localRank, @Nullable Integer takenBy
) {
	/**
	 * Locates the key when the invocation wrote or skipped it. The invocation is read only for a key with a local
	 * rank, which exists only when the ordering ran and scored the key, so a ranking without an invocation yields
	 * null.
	 *
	 * @return the one-based `incomingSkipped + incomingPeak + localRank` when `localRank <= keys.length`,
	 * otherwise null because the key was unranked or past the window
	 */
	@Nullable
	public Integer position() {
		return this.localRank != null && this.localRank <= this.invocation.keys().length ?
			this.invocation.incomingSkipped() + this.invocation.incomingPeak() + this.localRank : null;
	}

	/**
	 * Reports whether this invocation passed the key to its list's remainder. The invocation is read only for a
	 * `RANKED` status, which always carries one; a ranking without an invocation received no key and yields false.
	 *
	 * @return true for an input key when the window was already spent, no candidate was in scope or none scored;
	 * for a ranked invocation, true for an input key without a local rank (unscored or outside the ranked scopes),
	 * and only when the selected prefix holds every scored key (`matched == keys.length`)
	 */
	public boolean handedOn() {
		return this.inInput && switch (this.status) {
			case NO_WINDOW, NOTHING_IN_SCOPE, NONE_MATCHED -> true;
			case RANKED -> this.invocation.matched() == this.invocation.keys().length && this.localRank == null;
			case NO_TEXT_SOURCE, NOT_REACHED, NO_CANDIDATES -> false;
		};
	}

	/**
	 * Locates the last entity this invocation wrote. Its key and composite are found at index
	 * `lastWrittenRank - 1` in the invocation's `keys` and `composites`.
	 *
	 * @return `localSkipped + written` when the invocation wrote at least one key, otherwise null
	 */
	@Nullable
	public Integer lastWrittenRank() {
		return this.invocation != null && this.invocation.written() > 0 ?
			this.invocation.localSkipped() + this.invocation.written() : null;
	}
}
