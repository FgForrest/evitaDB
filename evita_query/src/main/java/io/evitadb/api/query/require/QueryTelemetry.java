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

package io.evitadb.api.query.require;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.GenericConstraint;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.descriptor.ConstraintDomain;
import io.evitadb.api.query.descriptor.annotation.Child;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.descriptor.annotation.Creator;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;

/**
 * The `queryTelemetry` require constraint instructs the engine to measure and expose detailed query execution
 * metrics. When present, the response's extra-results section will contain an
 * {@link io.evitadb.api.requestResponse.extraResult.QueryTelemetry} DTO with a hierarchical breakdown of all
 * operations performed during query processing, including:
 *
 * - the query phase (`operation`) — e.g. planning, filtering, ordering, fetching
 * - when the step began (`start`, nanoseconds) — **not** a wall-clock timestamp and never renderable as a date.
 *   Embedded, it is a raw {@link System#nanoTime()} reading, i.e. a monotonic counter with no defined epoch; through
 *   a remote client it is normalized to the offset from the root step, so the root always reports `0`
 * - the wall-clock instant the query began (`startedAt`) — carried by the root step only, and the one value that
 *   anchors the whole tree in time so a profile can be correlated with logs or traces
 * - sub-steps (`steps`) that recursively decompose each phase into its constituent operations
 * - phase-specific arguments (`arguments`) — for example, which index was selected and at what estimated cost
 * - total time spent in each phase (`spentTime`, nanoseconds), covering that phase and everything nested below it
 *
 * This information is invaluable for diagnosing slow queries: it reveals which phase dominates the execution time.
 * Note that a parent's `spentTime` is *not* the sum of its children's — the remote APIs additionally expose the
 * difference as `selfTime`, which is how much of a phase is the phase itself rather than the phases inside it.
 *
 * The phase set is not guaranteed: a query whose index selection short-circuits, or a dry run, legitimately yields
 * a bare root with no steps at all. Clients must tolerate that.
 *
 * The constraint is never implicit — it must be explicitly included when telemetry is needed. Because gathering
 * telemetry adds measurable overhead (a clock reading and a node per query *phase*), it should be disabled in
 * production hot paths and reserved for development, debugging, or profiling sessions. Conversely, a query that does
 * not ask for telemetry pays nothing at all for it — not even the strings describing the steps that would have been
 * recorded.
 *
 * ## Additional parts of the profile
 *
 * A bare `queryTelemetry()` delivers the phase timings and the root metrics. Further parts of the profile are asked
 * for by {@link QueryTelemetryRequireConstraint} children, in any order and each at most once:
 *
 * - {@link QueryTelemetryPlan} (`plan()`) additionally exposes the internal formula tree the planner built, as
 *   {@link io.evitadb.api.requestResponse.extraResult.FormulaPlan} nodes attached to the phases that produced it —
 *   including the alternatives the planner considered and rejected, with the costs it estimated for them. Where the
 *   timings say *where* the query spent itself, the plan says *what it was doing*. It is opt-in because rendering
 *   it costs something, and because doing so inside the measured query perturbs the very numbers being measured: a
 *   run made with the plan is not directly comparable with one made without it.
 * - {@link QueryTelemetryTextMatching} (`textMatching()`) adds a record of how each `textMatches` search was
 *   prepared - the searched places, words, variants and expansions. Its {@link QueryTelemetryExpandedTerms}
 *   option (`expandedTerms(n)`) limits only how many expanded terms the record lists, never which terms the search
 *   uses.
 * - {@link QueryTelemetryTextRanking} (`textRanking()`) adds the ranking record for the query's relevance
 *   orderings.
 * - {@link QueryTelemetryExplainMissingPrimaryKeys} (`explainMissingPrimaryKeys(...)`) adds a record telling,
 *   for each named primary key, whether the entity exists in a queried scope, which filter constraint excluded it,
 *   or whether it made the returned page.
 *
 * The parts are constraints rather than values of one enumerated level, so that a part can carry parameters of its
 * own and parts combine freely. A container without children is still applicable - it asks for the timings, which
 * every profile carries - so normalizing a query never drops a bare `queryTelemetry()`.
 *
 * **Example**
 *
 * ```evitaql
 * queryTelemetry()
 * queryTelemetry(plan())
 * queryTelemetry(textMatching())
 * queryTelemetry(textMatching(), textRanking())
 * queryTelemetry(plan(), textMatching(expandedTerms(100)))
 * ```
 *
 * [Visit detailed user documentation](https://evitadb.io/documentation/query/requirements/telemetry#query-telemetry)
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@ConstraintDefinition(
	name = "queryTelemetry",
	shortDescription = "The constraint triggers computation of query telemetry (explaining what operations were " +
		"performed and how long they took) in extra results of the response; its children add further parts to " +
		"the profile.",
	userDocsLink = "/documentation/query/requirements/telemetry#query-telemetry"
)
public class QueryTelemetry extends AbstractRequireConstraintContainer implements GenericConstraint<RequireConstraint> {
	@Serial private static final long serialVersionUID = -5121347556508500340L;

	/**
	 * Rebuilds the constraint from children produced by a generic rewrite of the constraint tree, see
	 * {@link #getCopyWithNewChildren(RequireConstraint[], Constraint[])}. The children are validated exactly as
	 * those passed to the public constructor are.
	 *
	 * @param children the parts of the profile to ask for
	 */
	private QueryTelemetry(@Nonnull RequireConstraint[] children) {
		super(children);
		assertValidChildren();
	}

	/**
	 * Creates the bare `queryTelemetry()` constraint asking for the phase timings and the root metrics only.
	 */
	public QueryTelemetry() {
		super();
	}

	/**
	 * Creates the `queryTelemetry(...)` constraint asking for the phase timings, the root metrics and the passed
	 * additional parts of the profile.
	 *
	 * This is the constructor the constraint descriptor machinery reflects on - {@link Creator} marks it as *the*
	 * way to instantiate the constraint, which is what lets the EvitaQL parser, the query builders and the external
	 * API schemas derive the constraint's published signature from it. The children are optional: a missing array
	 * is the same as an empty one, which is what a bare `queryTelemetry()` is, and null items are left out.
	 *
	 * @param requirements additional parts of the profile, each at most once; `null` or empty for none
	 * @throws EvitaInvalidUsageException when one part is asked for more than once
	 */
	@Creator
	public QueryTelemetry(
		@Nullable @Child(uniqueChildren = true, domain = ConstraintDomain.QUERY_TELEMETRY)
		QueryTelemetryRequireConstraint... requirements
	) {
		super(requirements == null ? new QueryTelemetryRequireConstraint[0] : requirements);
		assertValidChildren();
	}

	/**
	 * Returns the additional parts of the profile this constraint asks for, in the order they were passed.
	 *
	 * @return the parts of the profile, empty for a bare `queryTelemetry()`
	 */
	@Nonnull
	public QueryTelemetryRequireConstraint[] getRequirements() {
		final RequireConstraint[] children = getChildren();
		final QueryTelemetryRequireConstraint[] requirements = new QueryTelemetryRequireConstraint[children.length];
		for (int i = 0; i < children.length; i++) {
			// the type of every child is verified on construction
			requirements[i] = (QueryTelemetryRequireConstraint) children[i];
		}
		return requirements;
	}

	/**
	 * Returns TRUE when the formula plan was requested via the {@link QueryTelemetryPlan} child.
	 *
	 * It is a dedicated accessor rather than a scan of the children at each call site because it is the single
	 * guard that keeps plan rendering out of every query that did not ask for one, and a named predicate is what
	 * makes that guard recognisable at the sites where it matters.
	 *
	 * @return TRUE when the formula plan should be rendered into the telemetry
	 */
	public boolean isPlanRequested() {
		for (RequireConstraint child : getChildren()) {
			if (child instanceof QueryTelemetryPlan) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Finds the request for the text-matching record among the direct children.
	 *
	 * @return the requested text-matching part, or null when absent
	 */
	@Nullable
	public QueryTelemetryTextMatching getTextMatching() {
		for (RequireConstraint child : getChildren()) {
			if (child instanceof QueryTelemetryTextMatching textMatching) {
				return textMatching;
			}
		}
		return null;
	}

	/**
	 * Checks whether a direct child asks for the ranking record.
	 *
	 * @return true when the ranking record was requested
	 */
	public boolean isTextRankingRequested() {
		for (final RequireConstraint child : getChildren()) {
			if (child instanceof QueryTelemetryTextRanking) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Finds the explanation request among the direct children.
	 *
	 * @return the explained-primary-keys part, or null when absent
	 */
	@Nullable
	public QueryTelemetryExplainMissingPrimaryKeys getExplainMissingPrimaryKeys() {
		for (final RequireConstraint child : getChildren()) {
			if (child instanceof QueryTelemetryExplainMissingPrimaryKeys explanation) {
				return explanation;
			}
		}
		return null;
	}

	/**
	 * A bare `queryTelemetry()` is a complete request - for the timings every profile carries - so the container is
	 * applicable even without children, and normalizing the query keeps it.
	 *
	 * @return always TRUE
	 */
	@Override
	public boolean isApplicable() {
		return true;
	}

	/**
	 * Creates a copy of this constraint, as every constraint is required to. The constraint takes no arguments, so
	 * the copy keeps the children of this one.
	 *
	 * @param newArguments the new arguments, which are ignored
	 * @return a new `queryTelemetry` constraint instance with the same children
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		return new QueryTelemetry(getChildren());
	}

	@Nonnull
	@Override
	public RequireConstraint getCopyWithNewChildren(
		@Nonnull RequireConstraint[] children,
		@Nonnull Constraint<?>[] additionalChildren
	) {
		Assert.isPremiseValid(
			additionalChildren.length == 0,
			"The `queryTelemetry` constraint takes no additional children."
		);
		return new QueryTelemetry(children);
	}

	/**
	 * Verifies that every child is a part of the profile and that no part is asked for twice. The external APIs
	 * cannot express a repeated part - their `queryTelemetry` object is keyed by the part's name - and a part that
	 * carries parameters would leave it undecided which of its two occurrences applies, so a repetition is refused
	 * rather than one of the occurrences silently winning.
	 *
	 * @throws EvitaInvalidUsageException when a child is not a {@link QueryTelemetryRequireConstraint} or a part is
	 *                                    present more than once
	 */
	private void assertValidChildren() {
		final RequireConstraint[] children = getChildren();
		for (int i = 0; i < children.length; i++) {
			final RequireConstraint child = children[i];
			if (!(child instanceof QueryTelemetryRequireConstraint)) {
				throw new EvitaInvalidUsageException(
					"The `queryTelemetry` constraint accepts only the parts of the profile as its children, " +
						"but `" + child + "` was passed."
				);
			}
			for (int j = 0; j < i; j++) {
				// a part is identified by its name - the key it has in the external APIs and the EvitaQL form
				if (children[j].getName().equals(child.getName())) {
					throw new EvitaInvalidUsageException(
						"The `queryTelemetry` constraint accepts each part of the profile at most once, " +
							"but `" + child.getName() + "` is present more than once."
					);
				}
			}
		}
	}
}
