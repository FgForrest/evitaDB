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

import io.evitadb.api.query.RequireConstraint;
import io.evitadb.exception.GenericEvitaInternalError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.Serializable;

import static io.evitadb.api.query.QueryConstraints.plan;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.REQUIRE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for {@link QueryTelemetryPlan} verifying construction, applicability, clone operations, string form and
 * equality contract.
 *
 * @author Jan Novotny (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("QueryTelemetryPlan constraint")
@Tag(CONTRACT)
@Tag(REQUIRE)
class QueryTelemetryPlanTest {

	@Nested
	@DisplayName("Construction and applicability")
	class ConstructionTest {

		@Test
		@DisplayName("should create an applicable instance without arguments via factory")
		void shouldCreateApplicableInstanceWithoutArgumentsViaFactory() {
			final QueryTelemetryPlan plan = plan();

			assertNotNull(plan);
			assertEquals(0, plan.getArguments().length);
			assertTrue(plan.isApplicable());
			assertInstanceOf(QueryTelemetryRequireConstraint.class, plan);
		}
	}

	@Nested
	@DisplayName("Clone operations")
	class CloneTest {

		@Test
		@DisplayName("should clone with no arguments")
		void shouldCloneWithNoArguments() {
			final RequireConstraint cloned = plan().cloneWithArguments(new Serializable[0]);

			assertEquals(plan(), cloned);
		}

		@Test
		@DisplayName("should refuse to clone with arguments")
		void shouldRefuseToCloneWithArguments() {
			final GenericEvitaInternalError exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> plan().cloneWithArguments(new Serializable[]{1})
			);
			assertTrue(exception.getMessage().contains("`plan`"), exception.getMessage());
		}
	}

	@Nested
	@DisplayName("String representation and equality")
	class ToStringAndEqualityTest {

		@Test
		@DisplayName("should be written as plan rather than as the class name")
		void shouldBeWrittenAsPlan() {
			assertEquals("plan()", plan().toString());
		}

		@Test
		@DisplayName("should conform to equals and hashCode contract")
		void shouldConformToEqualsAndHashContract() {
			assertNotSame(plan(), plan());
			assertEquals(plan(), plan());
			assertEquals(plan().hashCode(), plan().hashCode());
		}
	}
}
