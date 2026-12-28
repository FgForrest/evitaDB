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

package io.evitadb.spike;

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.descriptor.ConstraintDescriptorProvider;
import io.evitadb.api.query.descriptor.ConstraintType;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.Not;
import io.evitadb.api.query.filter.Or;
import io.evitadb.externalApi.api.catalog.dataApi.builder.constraint.AllowedConstraintPredicate;
import io.evitadb.externalApi.api.catalog.dataApi.builder.constraint.ContainerKey;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ManagedEntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ReferenceDataLocator;
import org.openjdk.jmh.annotations.*;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Measures the complete schema key, including lexicographic ordering of the allowed constraint names.
 * Put each server jar before the benchmark jar on the class path to compare implementations.
 */
@State(Scope.Thread)
@Fork(value = 2, jvmArgs = {"-Xms256m", "-Xmx256m", "-XX:+UseSerialGC", "-Xbatch"})
@Warmup(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class ContainerKeyBenchmark {
	/** Compare two explicit constraints with a synthetic set containing every filter constraint. */
	@Param({"small", "full"})
	private String constraints;
	private ContainerKey key;

	/** Build the policy and the reference locator outside the measured operation. */
	@Setup
	@SuppressWarnings("unchecked")
	public void setUp() {
		final Set<Class<? extends Constraint<?>>> allowed = "small".equals(this.constraints) ?
			Set.of(And.class, Or.class) :
			ConstraintDescriptorProvider.getConstraints(ConstraintType.FILTER)
				.stream()
				.<Class<? extends Constraint<?>>>map(it -> (Class<? extends Constraint<?>>) it.constraintClass())
				.collect(Collectors.toUnmodifiableSet());
		final AllowedConstraintPredicate policy = new AllowedConstraintPredicate(
			FilterConstraint.class, Set.of(And.class, Or.class), allowed, Set.of(Not.class)
		) {};
		this.key = new ContainerKey(
			ConstraintType.FILTER,
			new ReferenceDataLocator(new ManagedEntityTypePointer("typÈ𝄞"), "ref"),
			policy
		);
	}

	/** @return the complete hash used to identify the container in an API schema */
	@Benchmark
	@Nonnull
	public String container() {
		return this.key.toHash();
	}
}
