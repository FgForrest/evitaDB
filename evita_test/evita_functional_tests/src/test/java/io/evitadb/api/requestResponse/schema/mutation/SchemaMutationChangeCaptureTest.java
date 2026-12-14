/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api.requestResponse.schema.mutation;

import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.MutationPredicateContext;
import io.evitadb.api.requestResponse.mutation.StreamDirection;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.List;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Checks which entity type the schema captures of one transaction carry, when the predicate context passes from an
 * entity schema mutation to a catalog-wide one.
 */
@DisplayName("Schema mutation change capture")
@Tag(CONTRACT)
@Tag(CDC)
@Tag(SCHEMA)
class SchemaMutationChangeCaptureTest {

	/**
	 * Predicate admitting every mutation, so that only the context decides what the captures carry.
	 */
	private static class AcceptingPredicate extends MutationPredicate {

		/**
		 * Binds the predicate to the context the captures are created from.
		 *
		 * @param context the context shared by all mutations of the transaction
		 */
		AcceptingPredicate(@Nonnull MutationPredicateContext context) {
			super(context);
		}

		@Override
		public boolean test(Mutation mutation) {
			return true;
		}
	}

	/**
	 * A catalog-wide mutation following an entity schema mutation in the same transaction must not report that
	 * entity's type.
	 */
	@Test
	@DisplayName("Should not carry the entity type of a preceding entity schema mutation")
	void shouldNotCarryEntityTypeOfPrecedingEntitySchemaMutation() {
		final MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);
		context.setVersion(1L, 2, OffsetDateTime.now());
		final MutationPredicate predicate = new AcceptingPredicate(context);

		final List<ChangeCatalogCapture> entityCaptures = new CreateEntitySchemaMutation("product")
			.toChangeCatalogCapture(predicate, ChangeCaptureContent.HEADER)
			.toList();
		final String typeAfterEntityMutation = context.getEntityType();
		final List<ChangeCatalogCapture> catalogCaptures = new ModifyCatalogSchemaDescriptionMutation("description")
			.toChangeCatalogCapture(predicate, ChangeCaptureContent.HEADER)
			.toList();

		assertEquals("product", entityCaptures.getFirst().entityType());
		assertEquals("product", typeAfterEntityMutation);
		assertEquals(1, catalogCaptures.size());
		assertNull(catalogCaptures.getFirst().entityType());
	}

	/**
	 * Mutations nested in an entity schema mutation keep the type their enclosing mutation set, including after a
	 * catalog-wide mutation cleared it.
	 */
	@Test
	@DisplayName("Should keep the entity type for mutations nested in an entity schema mutation")
	void shouldKeepEntityTypeForMutationsNestedInEntitySchemaMutation() {
		final MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);
		context.setVersion(1L, 2, OffsetDateTime.now());
		final MutationPredicate predicate = new AcceptingPredicate(context);

		final List<ChangeCatalogCapture> catalogCaptures = new ModifyCatalogSchemaDescriptionMutation("description")
			.toChangeCatalogCapture(predicate, ChangeCaptureContent.HEADER)
			.toList();
		final List<ChangeCatalogCapture> entityCaptures = new ModifyEntitySchemaMutation(
			"product", new ModifyEntitySchemaDescriptionMutation("description")
		)
			.toChangeCatalogCapture(predicate, ChangeCaptureContent.HEADER)
			.toList();

		assertNull(catalogCaptures.getFirst().entityType());
		assertEquals(2, entityCaptures.size());
		assertEquals("product", entityCaptures.get(0).entityType());
		assertEquals("product", entityCaptures.get(1).entityType());
	}
}
