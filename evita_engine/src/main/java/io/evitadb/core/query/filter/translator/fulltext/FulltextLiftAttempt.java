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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.filter.translator.fulltext.FulltextPostingsBudget.PreparedTerm;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;

/**
 * Charged cost and performed work from one lifting call, including refused preparations. One attempt records one
 * call; a second call with it fails.
 */
@NotThreadSafe
final class FulltextLiftAttempt {
	/** Set by `begin(int)`, so the attempt records a single call. */
	private boolean used;
	/** Whether the call reused an earlier lift of the same term. */
	private boolean memoHit;
	/** Whether the call returned null because its cost exceeded the allowance. */
	private boolean refused;
	/** Cost in the lifted budget unit, target postings plus owner postings: charged, reached at refusal or memoized. */
	private long chargedCost;
	/** Targets read, from the lifter's owner cache or through a lookup. */
	private int targetsRead;
	/** Targets whose owners had to be looked up because the lifter's owner cache missed them. */
	private int ownerLookups;
	/** Owner ids read to combine partitions, hash owner postings and project them, counting every repeated read. */
	private long ownerPostings;
	/** Owners of the lifted term, -1 while no lifted term exists. */
	private int uniqueOwners = -1;
	/** Requested owner-space place, replaced by the lifted term's place once a lift exists. */
	private int placeId;
	/** Lifted term, including a memoized one refused for its cost; null while no lift exists. */
	@Nullable private ExpandedTerm lifted;

	/** Creates an attempt for one input field view. */
	FulltextLiftAttempt() { }

	/**
	 * Claims the attempt before lifting starts.
	 * @param placeId requested owner-space place
	 */
	void begin(int placeId) {
		Assert.isPremiseValid(!this.used, "Fulltext lift evidence can only be used once.");
		this.used = true;
		this.placeId = placeId;
	}

	/**
	 * Counts a target read and any real partition lookup.
	 * @param lookedUp whether the target missed the lifter's owner cache
	 */
	void readTarget(boolean lookedUp) {
		this.targetsRead++;
		if (lookedUp) {
			this.ownerLookups++;
		}
	}

	/**
	 * Counts owner postings read while combining partitions or computing the owner hash.
	 * @param count number of owner ids read by the caller
	 */
	void readOwnerPostings(int count) {
		this.ownerPostings += count;
	}

	/**
	 * Saves a memoized result, whose preparation accounts for no work in this call.
	 * @param memoized earlier successful lift
	 * @param refused whether the memoized cost exceeds this call's allowance
	 */
	void reuse(@Nonnull PreparedTerm memoized, boolean refused) {
		this.memoHit = true;
		this.refused = refused;
		lifted(memoized, 0);
	}

	/**
	 * Saves the cost reached at an early refusal.
	 * @param cost target cardinality plus the fan-out priced before refusal
	 * @param ownerPostings owner postings unioned before refusal
	 */
	void refuse(long cost, long ownerPostings) {
		this.refused = true;
		this.chargedCost = cost;
		this.ownerPostings += ownerPostings;
	}

	/**
	 * Saves a successful lift and adds its union reads to the partition and hash reads already reported.
	 * @param prepared term and its charged cost
	 * @param ownerPostings owner postings unioned in this call, including duplicates
	 */
	void lifted(@Nonnull PreparedTerm prepared, long ownerPostings) {
		this.lifted = prepared.term();
		this.placeId = this.lifted.placeId();
		this.chargedCost = prepared.cost();
		this.uniqueOwners = this.lifted.postings().size();
		this.ownerPostings += ownerPostings;
	}

	/** @return whether the lift reused a previously prepared term */
	boolean memoHit() {
		return this.memoHit;
	}

	/** @return whether the lift returned null because its cost exceeded the allowance */
	boolean refused() {
		return this.refused;
	}

	/** @return charged cost on success or the cost reached at refusal */
	long chargedCost() {
		return this.chargedCost;
	}

	/** @return targets read in this call */
	int targetsRead() {
		return this.targetsRead;
	}

	/** @return real owner partition lookups in this call */
	int ownerLookups() {
		return this.ownerLookups;
	}

	/** @return owner postings read for partition assembly, hashing and projection, counting repeated reads */
	long ownerPostings() {
		return this.ownerPostings;
	}

	/** @return lifted cardinality, or -1 when refusal produced no lifted term and there was no memoized result */
	int uniqueOwners() {
		return this.uniqueOwners;
	}

	/** @return owner-space place of the lifted term, or the requested place when no result exists */
	int placeId() {
		return this.placeId;
	}

	/** @return lifted term including a memoized term refused for its cost, or null if no lift exists */
	@Nullable
	ExpandedTerm lifted() {
		return this.lifted;
	}
}
