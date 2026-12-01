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

package io.evitadb.api.functional.schema;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaClassInvalidException;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.Reference;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntity;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaTypeMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.function.Consumer;

import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that schema definitions reject query expressions as attribute types.
 */
@DisplayName("Expression attribute types")
@Tag(CONTRACT)
@Tag(SCHEMA)
class ExpressionAttributeTypeTest implements EvitaTestSupport {

	private static final String ATTRIBUTE_NAME = "condition";
	private TestPaths paths;
	private Evita evita;

	/** Defines a fresh catalog for each schema update. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ExpressionAttributeTypeTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the catalog and removes its files. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Rejects the type through the entity schema builder.
	 *
	 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
	 */
	@Test
	@DisplayName("Entity schema builder refuses an Expression attribute")
	void shouldRefuseExpressionInEntityBuilder() {
		assertRefused(Expression.class, session -> session.defineEntitySchema(Entities.PRODUCT)
			.withAttribute(ATTRIBUTE_NAME, Expression.class, whichIs -> whichIs.nullable()).updateVia(session));
	}

	/** Validates the definition paths that receive schema mutations directly. */
	@Nested
	@DisplayName("Raw schema mutations")
	class RawMutationTest {

		/**
		 * Rejects raw entity attribute creation.
		 *
		 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
		 */
		@Test
		@DisplayName("Raw entity schema mutation refuses an Expression attribute")
		void shouldRefuseRawEntityExpressionAttribute() {
			defineProduct();
			assertRefused(Expression.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(Entities.PRODUCT, createAttribute(Expression.class))
			));
		}

		/**
		 * Rejects raw reference attribute creation.
		 *
		 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
		 */
		@Test
		@DisplayName("Raw reference schema mutation refuses an Expression attribute")
		void shouldRefuseRawReferenceExpressionAttribute() {
			ExpressionAttributeTypeTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.BRAND).updateVia(session);
				session.defineEntitySchema(Entities.PRODUCT)
					.withReferenceToEntity(Entities.BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE)
					.updateVia(session);
			});
			assertRefused(Expression.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT,
					new ModifyReferenceAttributeSchemaMutation(Entities.BRAND, createAttribute(Expression.class))
				)
			));
		}

		/**
		 * Rejects raw global attribute creation.
		 *
		 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
		 */
		@Test
		@DisplayName("Raw catalog schema mutation refuses a global Expression attribute")
		void shouldRefuseRawGlobalExpressionAttribute() {
			assertRefused(Expression.class, session -> session.updateCatalogSchema(
				new CreateGlobalAttributeSchemaMutation(
					ATTRIBUTE_NAME, null, null, AttributeUniquenessType.NOT_UNIQUE,
					GlobalAttributeUniquenessType.NOT_UNIQUE, false, false, false, true, false, Expression.class,
					null, 0
				)
			));
		}

		/**
		 * Rejects a mutation that would retype an existing attribute.
		 *
		 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
		 */
		@Test
		@DisplayName("Raw schema mutation refuses to retype an attribute to Expression")
		void shouldRefuseRetypingAttributeToExpression() {
			ExpressionAttributeTypeTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withAttribute(ATTRIBUTE_NAME, String.class, whichIs -> whichIs.nullable()).updateVia(session);
			});
			assertRefused(Expression.class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					Entities.PRODUCT, new ModifyAttributeSchemaTypeMutation(ATTRIBUTE_NAME, Expression.class, 0)
				)
			));
		}

		/**
		 * Rejects Expression arrays as well as scalar values.
		 *
		 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
		 */
		@Test
		@DisplayName("Raw schema mutation refuses an Expression array attribute")
		void shouldRefuseExpressionArrayAttribute() {
			defineProduct();
			assertRefused(Expression[].class, session -> session.updateEntitySchema(
				new ModifyEntitySchemaMutation(Entities.PRODUCT, createAttribute(Expression[].class))
			));
		}
	}

	/**
	 * Rejects an implicit attribute schema inferred from the first entity write.
	 *
	 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
	 */
	@Test
	@DisplayName("First entity write refuses to add an implicit Expression attribute")
	void shouldRefuseImplicitExpressionAttributeOnFirstWrite() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.verifySchemaButAllow(EvolutionMode.ADDING_ATTRIBUTES).updateVia(session);
		});
		assertRefused(Expression.class, session -> session.createNewEntity(Entities.PRODUCT, 1)
			.setAttribute(ATTRIBUTE_NAME, ExpressionFactory.parse("1 > 0")).upsertVia(session));
	}

	/**
	 * Rejects the type declared in an annotated model.
	 *
	 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
	 */
	@Test
	@DisplayName("Annotated model refuses an Expression attribute")
	void shouldRefuseExpressionInAnnotatedModel() {
		assertModelRefused(ProductModel.class);
	}

	/**
	 * Rejects the type declared on the reference type of an annotated model.
	 *
	 * @throws AssertionError when the type is accepted or the diagnostic omits the attribute or type
	 */
	@Test
	@DisplayName("Annotated reference model refuses an Expression attribute")
	void shouldRefuseExpressionInAnnotatedReferenceModel() {
		assertModelRefused(ProductWithBrandModel.class);
	}

	/** Creates an existing collection for the raw mutation tests. */
	private void defineProduct() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.updateVia(session);
		});
	}

	/**
	 * Creates a raw nullable attribute definition.
	 *
	 * @param type the requested attribute type
	 * @return the attribute creation mutation
	 */
	@Nonnull
	private static CreateAttributeSchemaMutation createAttribute(@Nonnull Class<? extends Serializable> type) {
		return new CreateAttributeSchemaMutation(
			ATTRIBUTE_NAME, null, null, null, null, null, false, true, false, type, null, 0
		);
	}

	/**
	 * Checks the exception and the diagnostic from a schema definition route.
	 *
	 * @param type the requested attribute type
	 * @param update the attempted update
	 * @throws AssertionError when the update does not produce the expected refusal
	 */
	private void assertRefused(@Nonnull Class<?> type, @Nonnull Consumer<EvitaSessionContract> update) {
		final InvalidSchemaMutationException exception = assertThrows(
			InvalidSchemaMutationException.class, () -> this.evita.updateCatalog(TEST_CATALOG, update)
		);
		assertAttributeTypeDiagnostic(type, exception.getMessage());
	}

	/**
	 * Checks that the model analyzer refuses a model declaring an `Expression` attribute.
	 *
	 * @param modelClass the annotated model class
	 * @throws AssertionError when the model is accepted or the diagnostic omits the attribute or type
	 */
	private void assertModelRefused(@Nonnull Class<?> modelClass) {
		final SchemaClassInvalidException exception = assertThrows(
			SchemaClassInvalidException.class,
			() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchemaFromModelClass(modelClass);
			})
		);
		final InvalidSchemaMutationException cause =
			assertInstanceOf(InvalidSchemaMutationException.class, exception.getCause());
		assertAttributeTypeDiagnostic(Expression.class, cause.getMessage());
	}

	/**
	 * Checks that an unsupported type diagnostic identifies the attribute and the type.
	 *
	 * @param type the requested attribute type
	 * @param message the refusal diagnostic
	 * @throws AssertionError when the diagnostic omits the attribute or type
	 */
	private static void assertAttributeTypeDiagnostic(@Nonnull Class<?> type, @Nonnull String message) {
		assertTrue(message.contains("`" + ATTRIBUTE_NAME + "`"), message);
		assertTrue(message.contains("`" + type.getSimpleName() + "` is not a supported attribute type"), message);
	}

	/**
	 * Declares an attribute through the model analyzer.
	 *
	 * @param condition the expression proposed as an attribute
	 */
	@Entity(name = Entities.PRODUCT)
	public record ProductModel(@Attribute Expression condition) {
	}

	/**
	 * Declares a reference whose attribute the model analyzer reads from the reference type.
	 *
	 * @param brand the reference carrying the attribute
	 */
	@Entity(name = Entities.PRODUCT)
	public record ProductWithBrandModel(@Reference(managed = false) BrandModel brand) {
	}

	/**
	 * Declares a reference attribute through the model analyzer.
	 *
	 * @param brand the primary key of the referenced brand
	 * @param condition the expression proposed as a reference attribute
	 */
	public record BrandModel(@ReferencedEntity int brand, @Attribute Expression condition) {
	}
}
