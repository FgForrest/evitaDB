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
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.io.Serial;
import java.io.Serializable;

/**
 * The `plan` constraint asks the {@link QueryTelemetry} profile to carry the **formula plan** - the structure of
 * the boolean formula the planner built - alongside the timings, as
 * {@link io.evitadb.api.requestResponse.extraResult.FormulaPlan} nodes attached to the phases that produced them. It
 * takes effect only as a direct child of {@link QueryTelemetry}; placed anywhere else it is accepted but ignored, as
 * the other constraints written only inside one container are. The EvitaQL name is `plan` (not `queryTelemetryPlan`),
 * because nesting inside `queryTelemetry` already provides sufficient disambiguation.
 *
 * Where the timings say *where* the query spent itself, the plan says *why*: it exposes the shape of the
 * computation, every index-selection alternative the planner costed - including the ones it rejected - the cost it
 * estimated for each part, and the cost that part really incurred.
 *
 * Rendering the plan is O(formula nodes) of structure building per described phase, which is why it is not free and
 * not implied by a bare `queryTelemetry()`. **Asking for the plan can change the profile's own numbers** - the
 * rendering happens inside the measured query - so a run made with the plan is not directly comparable with one made
 * without it. Re-running the query to get the deeper view is the expected workflow, and it is strictly better than
 * charging every telemetry consumer for a plan they did not ask for.
 *
 * What it never does is compute anything. Rejected plan alternatives are described but not executed, so the parts of
 * the plan the engine decided not to run report their result as "not computed" rather than being run to fill the
 * field in.
 *
 * **Example**
 *
 * ```evitaql
 * queryTelemetry(
 *    plan()
 * )
 * ```
 *
 * [Visit detailed user documentation](https://evitadb.io/documentation/query/requirements/telemetry#the-formula-plan)
 *
 * @see QueryTelemetry
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@ConstraintDefinition(
	name = "plan",
	shortDescription = "The constraint adds the formula plan the query engine built (including the rejected " +
		"alternatives and their estimated costs) to the query telemetry.",
	userDocsLink = "/documentation/query/requirements/telemetry#the-formula-plan",
	supportedIn = ConstraintDomain.QUERY_TELEMETRY
)
public class QueryTelemetryPlan extends AbstractRequireConstraintLeaf
	implements QueryTelemetryRequireConstraint, GenericConstraint<RequireConstraint> {
	@Serial private static final long serialVersionUID = 3528497211744830416L;
	/**
	 * The EvitaQL name - shorter than the one derived from the class name, because the constraint is only ever
	 * written inside `queryTelemetry`.
	 */
	private static final String CONSTRAINT_NAME = "plan";

	/**
	 * Creates the `plan()` constraint.
	 */
	@Creator
	public QueryTelemetryPlan() {
		super(CONSTRAINT_NAME);
	}

	/**
	 * Creates a copy of this constraint, as every constraint is required to. The constraint takes no arguments, so
	 * the only copy there is is a plain `plan()`.
	 *
	 * @param newArguments the new arguments, which must be empty
	 * @return a new `plan` constraint instance
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		Assert.isPremiseValid(
			newArguments.length == 0,
			"The `plan` constraint takes no arguments."
		);
		return new QueryTelemetryPlan();
	}

}
