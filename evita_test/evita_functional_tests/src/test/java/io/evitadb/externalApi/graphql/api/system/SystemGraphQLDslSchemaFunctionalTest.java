/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.externalApi.graphql.api.system;

import graphql.language.AstPrinter;
import graphql.language.FieldDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressChangeDescriptor;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.tester.GraphQLSchemaTester;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import javax.annotation.Nonnull;
import java.util.List;

import static io.evitadb.externalApi.graphql.api.testSuite.TestDataGenerator.GRAPHQL_THOUSAND_PRODUCTS;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.not;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for GraphQL system DSL endpoint.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@Tag(GRAPHQL)
@Tag(EXTERNAL_API)
@Tag(QUERY)
@Tag(SCHEMA)
public class SystemGraphQLDslSchemaFunctionalTest extends SystemGraphQLEndpointFunctionalTest {

	@Test
	@UseDataSet(GRAPHQL_THOUSAND_PRODUCTS)
	@DisplayName("Should return DSL of GraphQL schema")
	void shouldReturnDslOfGraphQLSchema(GraphQLSchemaTester tester) {
		tester.test(SYSTEM_URL)
			.executeAndExpectOkAndThen()
			.body(not(emptyOrNullString()));
	}

	@Test
	@UseDataSet(GRAPHQL_THOUSAND_PRODUCTS)
	@DisplayName("Should expose the conflict-resolution schema mutations in the system GraphQL DSL")
	void shouldExposeConflictResolutionMutationsInSystemGraphQLDsl(GraphQLSchemaTester tester) {
		// the 5 conflict-resolution schema mutations must be members of the schema-mutation unions and
		// resolvable as output object types in the system schema (asserting presence, not merely a
		// successful build: a silently dropped union member would boot green yet vanish from the DSL)
		tester.test(SYSTEM_URL)
			.executeAndExpectOkAndThen()
			.body(allOf(
				containsString("ModifyCatalogSchemaConflictResolutionMutation"),
				containsString("ModifyEntitySchemaConflictResolutionMutation"),
				containsString("SetAttributeSchemaConflictResolutionOverrideMutation"),
				containsString("SetAssociatedDataSchemaConflictResolutionOverrideMutation"),
				containsString("SetReferenceSchemaConflictResolutionOverrideMutation")
			));
	}
	/** Checks the version descriptions and nullable scalar types in the served GraphQL DSL. */
	@Test
	@UseDataSet(GRAPHQL_THOUSAND_PRODUCTS)
	@DisplayName("Should expose shared progress descriptions on the existing GraphQL field types")
	void shouldExposeSharedProgressDescriptions(@Nonnull GraphQLSchemaTester tester) {
		final String dsl = tester.test(SYSTEM_URL).executeAndExpectOkAndThen().extract().asString();
		final TypeDefinitionRegistry schema = new SchemaParser().parse(dsl);
		for (final String type : List.of("EngineMutationProgressChange", "EngineMutationProgressStatus")) {
			final ObjectTypeDefinition progress = schema.getType(type, ObjectTypeDefinition.class).orElseThrow();
			assertProgressVersion(progress, EngineMutationProgressChangeDescriptor.CATALOG_VERSION, "Long");
			assertProgressVersion(progress, EngineMutationProgressChangeDescriptor.CATALOG_SCHEMA_VERSION, "Int");
		}
	}

	/** Checks one version field as served, including its type and description. */
	private static void assertProgressVersion(
		@Nonnull ObjectTypeDefinition progress, @Nonnull PropertyDescriptor descriptor, @Nonnull String type
	) {
		final FieldDefinition field = progress.getFieldDefinitions().stream()
			.filter(candidate -> candidate.getName().equals(descriptor.name()))
			.findFirst()
			.orElseThrow();
		final String description = field.getDescription().getContent().strip();
		assertEquals(descriptor.description().strip(), description, field.getName());
		assertTrue(description.contains("Has a value only"), field.getName());
		assertEquals(type, AstPrinter.printAst(field.getType()), field.getName());
	}

}
