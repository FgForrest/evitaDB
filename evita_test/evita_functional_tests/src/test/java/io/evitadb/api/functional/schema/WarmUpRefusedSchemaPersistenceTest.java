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

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.SettledStateLatch;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaEditor;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.RemoveAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaAcceleratedMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.dataType.Scope;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.store.catalog.DefaultCatalogPersistenceService;
import io.evitadb.store.catalog.DefaultEntityCollectionPersistenceService;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.asciiFolding;
import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.czechStemming;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.core.expression.trigger.IndexingExpressionInputCells.PREFLIGHT_FRAME;
import static io.evitadb.core.expression.trigger.IndexingExpressionInputCells.TRIGGER_BUILD_FRAME;
import static io.evitadb.core.expression.trigger.IndexingExpressionInputCells.hasCatalogFrame;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.utils.ReflectionUtils.getNonnullFieldValue;
import static io.evitadb.utils.ExceptionUtils.getRootCause;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Guards #1466 - a schema change refused by catalog-schema validation in a `WARMING_UP` catalog must not reach the
 * disk, and must not load silently on the next open.
 *
 * The refusal alone does not achieve that, because the refusal and the write are performed by different actors.
 * {@code EvitaSession#closeInternal} validates before it flushes, so the refused session performs no write of its
 * own - but by then {@link io.evitadb.core.collection.EntityCollection#updateSchema} has already exchanged the
 * invalid schema into the running catalog and put an {@code EntitySchemaStoragePart} into the data-store buffer, and
 * warm-up has no undo for that exchange. Every later publisher would therefore write it out:
 * {@code Catalog#terminateInternally} on an ordinary {@code Evita#close()}, and any subsequent session close, a
 * read-only one included. What stops all of them at once is the unpublishable barrier the refusal raises - see
 * {@code Catalog#markUnpublishableDueToInvalidSchema}.
 *
 * The guarantee is not specific to one validation rule - {@code SealedCatalogSchema#validate()} fans out to every
 * entity and reference schema, so every rule reachable from there has the same exposure. Three independent rules are
 * therefore exercised below: the attribute filter-accelerator rule (the cheapest one to trigger from a raw mutation),
 * the reference rule that requires a managed referenced entity type to exist, and the reflected-reference rule that
 * requires the reference it reflects to resolve.
 *
 * The refusals also come from both directions, because the exposure does. An *additive* change declares something the
 * catalog cannot satisfy; a *removal* takes away what an existing declaration relied on, and it reaches the same
 * validation from the other side - see {@link InterlinkedCollectionRemoval}. Removal carries one hazard the additive
 * cases do not: it parks the collection's data file for retirement, so a publication that should not have happened
 * would not merely write a schema, it would unlink a file the previous bootstrap record still names.
 *
 * Each refusal is asserted on its **message**, never on the exception type alone - several unrelated refusals throw
 * `InvalidSchemaMutationException` and would satisfy a bare `assertThrows` while proving something else. And each
 * case is paired with a control that pushes the *same* schema element through legitimately and finds it on the far
 * side of a reopen, so an empty assertion cannot pass merely because the reopened schema was read wrongly. The
 * reopen is load-bearing twice over: it is the only honest way to ask what reached the disk, and it fails outright
 * if the close that precedes it did not release the engine's folder lock.
 *
 * {@link AttributeFilterAcceleratorRefusalTest} pins the same accelerator case from the schema API's side.
 *
 * A second refusal comes from inside the schema change rather than from its session's close: the build of the
 * expression triggers at the end of every schema change refuses a histogram reading an attribute the referenced entity
 * type does not have, after the change has been applied to its collections. It raises the same barrier, and the inline
 * flushes in the middle of the change must not publish ahead of it - see {@link TriggerBuildRefusal}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Schema refused in warm-up must not reach the disk")
@Tag(ENGINE)
@Tag(STORAGE)
@Tag(SCHEMA)
class WarmUpRefusedSchemaPersistenceTest implements EvitaTestSupport {

	private static final String ATTRIBUTE_CODE = "code";
	/** Name of a fulltext analyzer the catalog declares. */
	private static final String ANALYZER_NAMES = "names";
	private static final String REFERENCE_BRAND = "brand";
	/** An entity type deliberately never defined in the catalog, so a managed reference to it cannot validate. */
	private static final String NON_EXISTING_ENTITY_TYPE = "nonExistingEntityType";
	/** Name of the reflected reference declared on the category collection. */
	private static final String REFERENCE_REFLECTED_PRODUCTS = "productsInCategory";
	/** Name of the reference on the product collection that the reflected reference above points at. */
	private static final String REFERENCE_CATEGORY = "category";
	/** A reference name deliberately never declared, so a reflected reference to it cannot resolve. */
	private static final String NON_EXISTING_REFERENCE_NAME = "nonExistingReference";
	/** Primary key of the single category the interlinked pair is wired through. */
	private static final int CATEGORY_PK = 1;
	/** Primary key of the entity written by a session that closes successfully, and therefore publishes. */
	private static final int PUBLISHED_PRODUCT_PK = 1;
	/** Primary key of the entity written by the session whose close is refused, and which therefore never publishes. */
	private static final int DISCARDED_PRODUCT_PK = 2;
	/** An entity type holding one published entity, which the schema changes below remove or rename. */
	private static final String EXTRA = "extra";
	/** An entity type a schema change creates. */
	private static final String CREATED = "createdType";
	/** A second entity type a schema change creates, or the name a created collection is renamed to. */
	private static final String SECOND = "secondType";
	/** An entity type created implicitly, by a modification of an entity type that does not exist yet. */
	private static final String IMPLICIT = "implicitType";
	/** The name a renamed collection gets, or the first name in a chain of two renames. */
	private static final String RENAMED_ONCE = "renamedOnce";
	/** The second name in a chain of two renames. */
	private static final String RENAMED_TWICE = "renamedTwice";
	/** An entity type whose definition the payload preflight refuses before anything is exchanged. */
	private static final String PREFLIGHT_OWNER = "preflightOwner";
	/** Name of the histogram the schema changes below declare on a reference. */
	private static final String HISTOGRAM_NAME = "weights";
	/** An attribute of the brand that is never defined, so a histogram reading it cannot be built. */
	private static final String MISSING_ATTRIBUTE = "missing";
	/** An attribute of the brand a histogram reads, which the same schema change defines after the histogram. */
	private static final String WEIGHT_ATTRIBUTE = "weight";
	/** A global attribute the `extra` collection adopts. */
	private static final String GLOBAL_ATTRIBUTE = "globalWeight";
	/** A reference of the `extra` collection to itself, whose histogram reads the global attribute. */
	private static final String REFERENCE_SELF = "relatedExtra";
	/** Primary key of the entity the `extra` collection holds before every schema change. */
	private static final int EXTRA_PK = 1;
	/** Primary key of an entity written after a schema change, in the same session. */
	private static final int LATER_PK = 2;

	private TestPaths paths;
	private Evita evita;

	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("WarmUpRefusedSchemaPersistence");
		this.evita = new Evita(configuration());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	@Nested
	@DisplayName("refused by the attribute filter-accelerator rule")
	class AcceleratorRule {

		@Test
		@Tag(ATTRIBUTE)
		@DisplayName("should not persist an accelerator declared on an attribute with no filter index")
		void shouldNotPersistAnAcceleratorDeclaredOnAnAttributeWithNoFilterIndex() {
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();

			// the builder cannot express this state at all - it refuses the chain while assembling it - so the
			// mutation has to be submitted raw. Every other route into the schema (gRPC, REST, GraphQL, the WAL)
			// carries mutations the same way, which is what makes this the shape worth pinning
			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.updateEntitySchema(
								new ModifyEntitySchemaMutation(
									Entities.PRODUCT,
									new SetAttributeSchemaAcceleratedMutation(
										ATTRIBUTE_CODE,
										new ScopedAttributeFilterAccelerators(
											Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH
										)
									)
								)
							);
						}
					)
				);
			assertTrue(
				exception.getMessage().contains(AttributeFilterAccelerator.SUBSTRING_SEARCH.name()),
				() -> "The refusal must name the accelerator it refuses, but was: " + exception.getMessage()
			);
			assertTrue(
				exception.getMessage().contains("no filter index"),
				() -> "The refusal must name the missing filter index, but was: " + exception.getMessage()
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertEquals(
				Set.of(),
				reopenedSchema.getAttribute(ATTRIBUTE_CODE).orElseThrow().getAcceleratorsInScope(Scope.LIVE),
				"The refused accelerator must not survive the close that follows the refusal"
			);
		}

		@Test
		@Tag(ATTRIBUTE)
		@DisplayName("should persist an accelerator the same route accepts")
		void shouldPersistAnAcceleratorTheSameRouteAccepts() {
			// the control for the case above: the very same raw mutation, on an attribute that *is* filterable, must
			// come back from a reopen. Without it an empty accelerator set would also be the answer to a schema that
			// was read wrongly, or to an attribute that never carried the declaration in the first place
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.PRODUCT)
						.withoutGeneratedPrimaryKey()
						.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::filterable)
						.updateVia(session);
				}
			);
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							Entities.PRODUCT,
							new SetAttributeSchemaAcceleratedMutation(
								ATTRIBUTE_CODE,
								new ScopedAttributeFilterAccelerators(
									Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH
								)
							)
						)
					);
				}
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertEquals(
				Set.of(AttributeFilterAccelerator.SUBSTRING_SEARCH),
				reopenedSchema.getAttribute(ATTRIBUTE_CODE).orElseThrow().getAcceleratorsInScope(Scope.LIVE),
				"An accepted accelerator must survive the reopen - otherwise the assertion above proves nothing"
			);
		}
	}

	@Nested
	@DisplayName("refused by the managed-reference rule")
	class ManagedReferenceRule {

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not persist a managed reference to an entity type that does not exist")
		void shouldNotPersistAManagedReferenceToAnEntityTypeThatDoesNotExist() {
			// a second, entirely unrelated rule from the same `validate()` fan-out - the defect is a property of the
			// warm-up write path, not of the accelerator rule that first exposed it
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();

			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.updateEntitySchema(
								new ModifyEntitySchemaMutation(
									Entities.PRODUCT,
									new CreateReferenceSchemaMutation(
										REFERENCE_BRAND, null, null, Cardinality.ZERO_OR_ONE,
										NON_EXISTING_ENTITY_TYPE, true,
										null, false,
										false, false
									)
								)
							);
						}
					)
				);
			// pinned to the wording of the rule under test, not merely to the exception type:
			// `CreateReferenceSchemaMutation` has refusals of its own that throw the same type, and a bare
			// `assertThrows` would accept any of them
			assertTrue(
				exception.getMessage().contains(NON_EXISTING_ENTITY_TYPE)
					&& exception.getMessage().contains("is not present in catalog"),
				() -> "The refusal must name the missing entity type, but was: " + exception.getMessage()
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertFalse(
				reopenedSchema.getReference(REFERENCE_BRAND).isPresent(),
				"The refused reference must not survive the close that follows the refusal"
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should persist a managed reference the same route accepts")
		void shouldPersistAManagedReferenceTheSameRouteAccepts() {
			// the control for the case above - the same raw mutation against an entity type that does exist
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.BRAND)
						.withoutGeneratedPrimaryKey()
						.updateVia(session);
				}
			);
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(
							Entities.PRODUCT,
							new CreateReferenceSchemaMutation(
								REFERENCE_BRAND, null, null, Cardinality.ZERO_OR_ONE,
								Entities.BRAND, true,
								null, false,
								false, false
							)
						)
					);
				}
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertTrue(
				reopenedSchema.getReference(REFERENCE_BRAND).isPresent(),
				"An accepted reference must survive the reopen - otherwise the assertion above proves nothing"
			);
		}
	}

	/** An analyzer the catalog schema's own validation accepts, refused only once it is compiled. */
	@Nested
	@DisplayName("refused by the fulltext analyzer check")
	class FulltextAnalyzerCheck {

		/** A collection defined after the analyzer in the same session must not publish the analyzer mid-session. */
		@Test
		@Tag(FULLTEXT)
		@DisplayName("should not publish an analyzer that does not compile when the session then defines a collection")
		void shouldNotPublishAnAnalyzerThatDoesNotCompileMidSession() {
			// the analyzer check needs the installed analysis steps, so the catalog schema's own `validate()` accepts
			// this schema and only `Catalog#validateSchema()` refuses it. A mid-session publication asking `validate()`
			// alone would write the analyzer into a bootstrap record the load-time check of the analyzers then refuses.
			//
			// CALIBRATED (2026-11-03): pointing `Catalog#isSchemaValid` back at `getSchema().validate()` alone fails
			// this test; `FulltextAnalyzerValidationSchemaTest` passes either way and will not notice
			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							// a fold before the Czech stemmer does not compile in any language
							session.getCatalogSchema()
								.openForWrite()
								.withFulltextAnalyzer(ANALYZER_NAMES, a -> a.words(asciiFolding(), czechStemming()))
								.updateVia(session);
							// the mid-session publication, in the very same session as the analyzer
							session.defineEntitySchema(Entities.BRAND)
								.withoutGeneratedPrimaryKey()
								.updateVia(session);
						}
					)
				);
			assertTrue(
				exception.getMessage().contains("Fulltext analyzer `" + ANALYZER_NAMES + "`"),
				() -> "The refusal must name the analyzer, but was: " + exception.getMessage()
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			assertFalse(
				WarmUpRefusedSchemaPersistenceTest.this.readEntityTypes().contains(Entities.BRAND),
				"A collection defined after the analyzer must not publish the analyzer with it"
			);
			final boolean analyzerGone = WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getCatalogSchema().getFulltextAnalyzer(ANALYZER_NAMES).isEmpty();
				}
			);
			assertTrue(analyzerGone, "The refused analyzer must not survive the reopen");
		}

		/** The go-live operator compiles the analyzers before it publishes, and raises the barrier when one fails. */
		@Test
		@Tag(FULLTEXT)
		@DisplayName("should not publish an analyzer that does not compile when the session goes live")
		void shouldNotPublishAnAnalyzerThatDoesNotCompileWhenTheSessionGoesLive() {
			// `goLiveAndClose` terminates its session without `EvitaSession#closeInternal`, so the only check between
			// this analyzer and the ALIVE bootstrap record is `Catalog#validateSchema()` in the go-live operator.
			//
			// CALIBRATED (2026-11-03): pointing `MakeCatalogAliveMutationOperator` back at `getSchema().validate()`
			// alone fails this test; `shouldNotPublishTheRefusedSchemaWhenTheSameSessionGoesLive` refuses a rule that
			// `validate()` covers and passes either way
			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							// a fold before the Czech stemmer does not compile in any language
							session.getCatalogSchema()
								.openForWrite()
								.withFulltextAnalyzer(ANALYZER_NAMES, a -> a.words(asciiFolding(), czechStemming()))
								.updateVia(session);
							session.goLiveAndClose();
						}
					)
				);
			assertTrue(
				exception.getMessage().contains("Fulltext analyzer `" + ANALYZER_NAMES + "`"),
				() -> "The refusal must name the analyzer, but was: " + exception.getMessage()
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			final boolean analyzerGone = WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return session.getCatalogSchema().getFulltextAnalyzer(ANALYZER_NAMES).isEmpty();
				}
			);
			assertTrue(analyzerGone, "Going live must not publish the refused analyzer");
		}
	}

	@Nested
	@DisplayName("refused by the unresolved reflected-reference rule")
	class ReflectedReferenceRule {

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not persist a reflected reference whose target reference does not exist")
		void shouldNotPersistAReflectedReferenceWhoseTargetReferenceDoesNotExist() {
			// a THIRD rule from the same `validate()` fan-out, on the reflected-reference machinery this time - the
			// part of the schema whose validation reaches getters that can refuse to answer at all. Asserted on
			// `EvitaInvalidUsageException` because that is the family the refusal belongs to; measured, it arrives
			// as the `SchemaAlteringException` subtype, so this case does NOT on its own justify the wide catch at
			// the barrier - see the comment at `EvitaSession#closeInternal` for what does and does not
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();

			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
				EvitaInvalidUsageException.class,
				() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.defineEntitySchema(Entities.CATEGORY)
							.withoutGeneratedPrimaryKey()
							.withReflectedReferenceToEntity(
								REFERENCE_REFLECTED_PRODUCTS, Entities.PRODUCT, NON_EXISTING_REFERENCE_NAME,
								ReflectedReferenceSchemaEditor::withAttributesInherited
							)
							.updateVia(session);
					}
				)
			);

			final EntitySchemaContract reopenedSchema =
				WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertFalse(
				reopenedSchema.getReference(REFERENCE_REFLECTED_PRODUCTS).isPresent(),
				"The refused reflected reference must not survive the close that follows the refusal"
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should persist a reflected reference whose target reference exists")
		void shouldPersistAReflectedReferenceWhoseTargetReferenceExists() {
			// the control for the case above - the same reflected reference, against a target that resolves
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.CATEGORY)
						.withoutGeneratedPrimaryKey()
						.updateVia(session);
					session.defineEntitySchema(Entities.PRODUCT)
						.withoutGeneratedPrimaryKey()
						.withReferenceToEntity(
							REFERENCE_CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_ONE,
							ReferenceSchemaEditor::indexedForFilteringAndPartitioning
						)
						.updateVia(session);
				}
			);
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.getEntitySchemaOrThrowException(Entities.CATEGORY)
						.openForWrite()
						.withReflectedReferenceToEntity(
							REFERENCE_REFLECTED_PRODUCTS, Entities.PRODUCT, REFERENCE_CATEGORY,
							ReflectedReferenceSchemaEditor::withAttributesInherited
						)
						.updateVia(session);
				}
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertTrue(
						session.getEntitySchemaOrThrowException(Entities.CATEGORY)
							.getReference(REFERENCE_REFLECTED_PRODUCTS).isPresent(),
						"An accepted reflected reference must survive the reopen - otherwise the assertion above " +
							"proves nothing"
					);
				}
			);
		}
	}

	@Nested
	@DisplayName("removal of one side of an interlinked pair")
	class InterlinkedCollectionRemoval {

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not persist the removal of the collection a reflected reference targets")
		void shouldNotPersistTheRemovalOfTheCollectionAReflectedReferenceTargets() {
			// removal reaches the same `validate()` fan-out as every additive case above, but from the other side:
			// nothing was declared, the target of an existing declaration was taken away. `Catalog#removeEntitySchema`
			// drops the collection from the live schema accessor BEFORE it asks `flushMidSessionIfSchemaValid`, so the
			// mid-session publication is skipped and the refusal lands on the session close.
			//
			// CALIBRATION - this case does NOT pin the skip, and must not be read as doing so. Measured by disabling
			// the `isSchemaValid()` guard: this test still passes, because a mid-session flush here is a no-op for a
			// second, independent reason. `Catalog#flush` derives `changeOccurred` from the CATALOG schema version,
			// and `updateSchema` exchanges that version only after `removeEntitySchema` has returned - so at the
			// moment of the flush no version has moved and the removed collection is already out of the map that
			// would report one. The sibling that does pin the skip is
			// `shouldNotPublishTheHalfTornPairWhenTheSameSessionThenDefinesAnotherCollection`, where the later
			// collection definition supplies the change the flush needs
			WarmUpRefusedSchemaPersistenceTest.this.defineInterlinkedProductAndCategory();
			final List<String> dataFilesBefore =
				WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames();
			assertEquals(
				2, dataFilesBefore.size(),
				() -> "Both collections must have a data file before the removal, but was: " + dataFilesBefore
			);

			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.deleteCollection(Entities.PRODUCT);
						}
					)
				);
			assertTrue(
				exception.getMessage().contains(REFERENCE_REFLECTED_PRODUCTS),
				() -> "The refusal must name the reflected reference left without a target, but was: " +
					exception.getMessage()
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			assertEquals(
				Set.of(Entities.CATEGORY, Entities.PRODUCT),
				WarmUpRefusedSchemaPersistenceTest.this.readEntityTypes(),
				"A removal the close refuses must not survive that close"
			);
			// the durability half, which the schema assertion above cannot see: the removal also parked the
			// collection's data file for retirement, and a round that never publishes must DROP that retirement -
			// the file is still named by the bootstrap record this very reopen followed
			assertEquals(
				dataFilesBefore,
				WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames(),
				"A refused removal must not unlink the data file the published bootstrap record still names"
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not persist the removal of the collection a managed reference targets")
		void shouldNotPersistTheRemovalOfTheCollectionAManagedReferenceTargets() {
			// the mirror order, and a different rule: dropping the reflecting side leaves the ordinary managed
			// reference on the other side pointing at an entity type that is no longer in the catalog schema, which
			// `ReferenceSchema#validate` refuses rather than `ReflectedReferenceSchema#validate`
			WarmUpRefusedSchemaPersistenceTest.this.defineInterlinkedProductAndCategory();

			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.deleteCollection(Entities.CATEGORY);
						}
					)
				);
			assertTrue(
				exception.getMessage().contains(Entities.CATEGORY),
				() -> "The refusal must name the entity type that is gone, but was: " + exception.getMessage()
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			assertEquals(
				Set.of(Entities.CATEGORY, Entities.PRODUCT),
				WarmUpRefusedSchemaPersistenceTest.this.readEntityTypes(),
				"A removal the close refuses must not survive that close, whichever side of the pair it dropped"
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not publish the half-torn pair when the same session then defines another collection")
		void shouldNotPublishTheHalfTornPairWhenTheSameSessionThenDefinesAnotherCollection() {
			// this is the case `flushMidSessionIfSchemaValid` exists for, and the one where skipping the flush is
			// load-bearing rather than merely tidy. A mid-session publication here would write a bootstrap record
			// naming a catalog header the removed collection is no longer in, AND release the retirement parked for
			// its data file - unlinking a file the previous record still named. The barrier raised at the close
			// afterwards cannot take either of those back.
			//
			// CALIBRATED: disabling the `isSchemaValid()` guard in `Catalog#flushMidSessionIfSchemaValid` fails this
			// test, and the reopened catalog then holds `[CATEGORY, BRAND]` - the removal published and the product
			// collection is gone from the disk. Re-measure that if the guard or `Catalog#flush`'s change detection is
			// ever reworked; the sibling cases above pass either way and will not notice
			WarmUpRefusedSchemaPersistenceTest.this.defineInterlinkedProductAndCategory();
			final List<String> dataFilesBefore =
				WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames();

			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
				InvalidSchemaMutationException.class,
				() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.deleteCollection(Entities.PRODUCT);
						// the mid-session publication, in the very same session as the removal that broke the schema
						session.defineEntitySchema(Entities.BRAND)
							.withoutGeneratedPrimaryKey()
							.updateVia(session);
					}
				)
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			assertEquals(
				Set.of(Entities.CATEGORY, Entities.PRODUCT),
				WarmUpRefusedSchemaPersistenceTest.this.readEntityTypes(),
				"A collection defined after the removal must not publish the half-torn pair with it"
			);
			// the assertion is that nothing was UNLINKED, not that the folder came back unchanged. The collection
			// this session defined created its own data file on the way, and that file survives the refusal - no
			// published bootstrap record names it, which makes it inert dead space that costs disk and never
			// correctness (`.claude/rules/durability-model.md`). An unlink is the other direction, and is real damage
			assertTrue(
				WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames()
					.containsAll(dataFilesBefore),
				() -> "A collection defined after the removal must not release the retirement the removal parked, " +
					"but the folder no longer holds all of " + dataFilesBefore
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should persist the removal of both interlinked collections made in one session")
		void shouldPersistTheRemovalOfBothInterlinkedCollectionsMadeInOneSession() {
			assertBothSidesCanBeRemovedInOneSession(Entities.PRODUCT, Entities.CATEGORY);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should persist the removal of both interlinked collections dropped in the opposite order")
		void shouldPersistTheRemovalOfBothInterlinkedCollectionsDroppedInTheOppositeOrder() {
			assertBothSidesCanBeRemovedInOneSession(Entities.CATEGORY, Entities.PRODUCT);
		}

		/**
		 * The control for the three refusals above, and the guarantee they must not be read as contradicting: a
		 * circular pair CAN be dismantled, provided both removals happen inside one session.
		 *
		 * Neither order validates halfway through - whichever side goes first leaves the other one dangling - so this
		 * passes only because the skipped mid-session publication defers the decision to the close, by which point the
		 * schema is whole again. Without the control, every assertion above would also be satisfied by an engine that
		 * simply refused to drop a referenced collection at all.
		 *
		 * @param first  entity type to drop first; must not be null
		 * @param second entity type to drop second; must not be null
		 */
		private void assertBothSidesCanBeRemovedInOneSession(@Nonnull String first, @Nonnull String second) {
			WarmUpRefusedSchemaPersistenceTest.this.defineInterlinkedProductAndCategory();
			assertEquals(
				2, WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames().size(),
				"Both collections must have a data file before the removal"
			);

			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteCollection(first);
					session.deleteCollection(second);
				}
			);
			assertEquals(
				CatalogState.WARMING_UP,
				WarmUpRefusedSchemaPersistenceTest.this.evita.getCatalogState(TEST_CATALOG).orElse(null),
				"A session that leaves the schema whole must close without raising the barrier"
			);

			WarmUpRefusedSchemaPersistenceTest.this.reopenCatalog();
			assertEquals(
				Set.of(),
				WarmUpRefusedSchemaPersistenceTest.this.readEntityTypes(),
				"Both removals must survive the close that publishes them"
			);
			assertEquals(
				List.of(),
				WarmUpRefusedSchemaPersistenceTest.this.listCollectionDataFileNames(),
				"The record that superseded the pair must release both parked retirements"
			);
		}
	}

	@Nested
	@DisplayName("publication that happens before the session closes")
	class MidSessionPublication {

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not persist the refused schema when the same session then defines another collection")
		void shouldNotPersistTheRefusedSchemaWhenTheSameSessionThenDefinesAnotherCollection() {
			// the barrier is raised when the session CLOSES, so anything that publishes EARLIER in the same session
			// publishes the refused schema before there is a barrier to stop it. Creating a collection is such a
			// publication: `Catalog#createEntitySchema` runs a full flush inline and joins it while still in warm-up
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();

			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
				InvalidSchemaMutationException.class,
				() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.updateEntitySchema(
							new ModifyEntitySchemaMutation(
								Entities.PRODUCT,
								new CreateReferenceSchemaMutation(
									REFERENCE_BRAND, null, null, Cardinality.ZERO_OR_ONE,
									NON_EXISTING_ENTITY_TYPE, true,
									null, false,
									false, false
								)
							)
						);
						// the mid-session publication, in the very same session as the offending mutation
						session.defineEntitySchema(Entities.CATEGORY)
							.withoutGeneratedPrimaryKey()
							.updateVia(session);
					}
				)
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertFalse(
				reopenedSchema.getReference(REFERENCE_BRAND).isPresent(),
				"A collection defined after the offending mutation must not publish the refused schema with it"
			);
		}

		@Test
		@Tag(REFERENCE)
		@DisplayName("should not publish the refused schema when the same session goes live")
		void shouldNotPublishTheRefusedSchemaWhenTheSameSessionGoesLive() {
			// `goLiveAndClose` closes the session through its own termination path rather than through
			// `EvitaSession#closeInternal`, so the catalog-schema validation that guards an ordinary warm-up close
			// does not run for the session that calls it
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();

			// The go-live operator raises the barrier while holding the catalog's conflict key.
			// Waiting for deactivation covers the recovery that runs once the go-live operator
			// has finalized and released the key.
			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
				InvalidSchemaMutationException.class,
				() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.updateEntitySchema(
							new ModifyEntitySchemaMutation(
								Entities.PRODUCT,
								new CreateReferenceSchemaMutation(
									REFERENCE_BRAND, null, null, Cardinality.ZERO_OR_ONE,
									NON_EXISTING_ENTITY_TYPE, true,
									null, false,
									false, false
								)
							)
						);
						session.goLiveAndClose();
					}
				)
			);

			final EntitySchemaContract reopenedSchema = WarmUpRefusedSchemaPersistenceTest.this.reopenAndReadSchema();
			assertFalse(
				reopenedSchema.getReference(REFERENCE_BRAND).isPresent(),
				"Going live must not publish a schema the engine would refuse to accept"
			);
		}
	}

	@Nested
	@DisplayName("recovery from the refusal")
	class Recovery {

		@Test
		@Tag(MANAGEMENT)
		@DisplayName("should deactivate the catalog and hand back the last published state on activation")
		void shouldDeactivateTheCatalogAndHandBackTheLastPublishedStateOnActivation() {
			// published, because the session that wrote them closed successfully: the schema and one entity
			WarmUpRefusedSchemaPersistenceTest.this.defineProductWithPlainAttribute();
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.createNewEntity(Entities.PRODUCT, PUBLISHED_PRODUCT_PK).upsertVia(session);
				}
			);

			// never published: a second entity, and then the schema change this session's close refuses. Both are
			// applied in memory - the refusal comes from validating the whole schema at close - and neither reaches
			// the disk, which is exactly the trade the recovery makes.
			// The managed-reference rule is the one used here rather than the accelerator rule: an accelerator on a
			// collection that already holds entities is refused by a pre-flight check instead, before any exchange
			// happens, so it would leave nothing to recover FROM and the test would pass without proving anything
			final InvalidSchemaMutationException exception =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG,
					InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.createNewEntity(Entities.PRODUCT, DISCARDED_PRODUCT_PK).upsertVia(session);
							session.updateEntitySchema(
								new ModifyEntitySchemaMutation(
									Entities.PRODUCT,
									new CreateReferenceSchemaMutation(
										REFERENCE_BRAND, null, null, Cardinality.ZERO_OR_ONE,
										NON_EXISTING_ENTITY_TYPE, true,
										null, false,
										false, false
									)
								)
							);
						}
					)
				);
			assertTrue(
				exception.getMessage().contains(NON_EXISTING_ENTITY_TYPE)
					&& exception.getMessage().contains("is not present in catalog"),
				() -> "The recovery must be driven by the catalog-schema validation refusal, but was: "
					+ exception.getMessage()
			);

			// the deactivation has settled by now - `assertRefusalRaisesTheBarrier` waited for it - but the
			// lifecycle mutation carrying it releases its conflict key only as it finalizes, a moment later
			CatalogUnpublishableBarrierAssertions.activateWithConflictRetry(
				WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG
			);

			WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertFalse(
						session.getEntitySchemaOrThrowException(Entities.PRODUCT)
							.getReference(REFERENCE_BRAND).isPresent(),
						"Activation must hand back the schema of the last state the catalog published"
					);
					assertTrue(
						session.getEntity(Entities.PRODUCT, PUBLISHED_PRODUCT_PK).isPresent(),
						"An entity written by a session that closed successfully must survive the recovery"
					);
					assertFalse(
						session.getEntity(Entities.PRODUCT, DISCARDED_PRODUCT_PK).isPresent(),
						"An entity written by the refused session must not survive it - it was never published"
					);
				}
			);
		}

		/** A warm-up copy that fails partway through leaves the published source available for an ALIVE rename. */
		@Test
		@Tag(MANAGEMENT)
		@DisplayName("should retry the same rename after a failed warm-up copy and go-live")
		void shouldRenameAfterWarmUpCopyFails() {
			final Evita engine = WarmUpRefusedSchemaPersistenceTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(EXTRA).updateVia(session);
				session.createNewEntity(EXTRA, EXTRA_PK).upsertVia(session);
			});
			final List<String> filesBefore = listCollectionDataFileNames();
			final IOException failure = new IOException("Simulated collection snapshot output failure");
			failRenameCopy(engine, new UncheckedIOException(failure));
			final RuntimeException refusal = CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				engine, TEST_CATALOG, RuntimeException.class, () -> engine.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false));
				})
			);
			assertSame(failure, getRootCause(refusal));

			assertAll(
				() -> assertEquals(filesBefore, listCollectionDataFileNames(), "The unfinished copy must be deleted"),
				() -> {
					CatalogUnpublishableBarrierAssertions.activateWithConflictRetry(engine, TEST_CATALOG);
					assertTrue(isEntityStored(EXTRA, EXTRA_PK));
					assertFalse(readEntityTypes().contains(RENAMED_ONCE));
					engine.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
					assertEquals(CatalogState.ALIVE, engine.getCatalogState(TEST_CATALOG).orElseThrow());
					engine.updateCatalog(TEST_CATALOG, session -> {
						assertTrue(session.renameCollection(EXTRA, RENAMED_ONCE));
					}, WAIT_FOR_CHANGES_VISIBLE);
					reopenCatalog();
					assertEquals(CatalogState.ALIVE, WarmUpRefusedSchemaPersistenceTest.this.evita
						.getCatalogState(TEST_CATALOG).orElseThrow());
					assertFalse(readEntityTypes().contains(EXTRA));
					assertTrue(isEntityStored(RENAMED_ONCE, EXTRA_PK));
				}
			);
		}

		/**
		 * A failed warm-up copy beside a foreign file at the rename's next generation deletes only its own unfinished
		 * copy, which it wrote one generation higher.
		 */
		@Test
		@Tag(MANAGEMENT)
		@DisplayName("should keep a foreign file at the next generation when the warm-up rename copy fails")
		void shouldKeepUnrelatedFileWhenRenameCopyFails() throws IOException {
			final Evita engine = WarmUpRefusedSchemaPersistenceTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(EXTRA).updateVia(session);
				session.createNewEntity(EXTRA, EXTRA_PK).upsertVia(session);
			});
			final DefaultCatalogPersistenceService storage = storageOf(engine);
			final CollectionFileReference source = storage.getCatalogHeader(0L)
				.getEntityTypeFileIndexIfExists(EXTRA).orElseThrow();
			final Path foreignFile = new CollectionFileReference(
				RENAMED_ONCE, source.entityTypePrimaryKey(), source.fileIndex() + 1, null
			).toFilePath(storage.getCatalogStoragePath());
			final byte[] foreignBytes = {1, 2, 3};
			Files.write(foreignFile, foreignBytes, StandardOpenOption.CREATE_NEW);
			final List<String> filesBefore = listCollectionDataFileNames();
			final IOException failure = new IOException("Simulated collection snapshot output failure");
			failRenameCopy(engine, new UncheckedIOException(failure));

			final RuntimeException refusal = CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				engine, TEST_CATALOG, RuntimeException.class, () -> engine.updateCatalog(TEST_CATALOG, session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false));
				})
			);

			// the injected failure is the root cause only when the copy ran past the occupied generation
			assertSame(failure, getRootCause(refusal));
			assertAll(
				() -> assertEquals(filesBefore, listCollectionDataFileNames(), "Only the unfinished copy may go"),
				() -> assertArrayEquals(foreignBytes, Files.readAllBytes(foreignFile))
			);
		}

		/** An `Error` from the warm-up copy deletes the unfinished file and raises the barrier like any refusal. */
		@Test
		@Tag(MANAGEMENT)
		@DisplayName("should delete the unfinished copy and deactivate when the rename copy fails with an error")
		void shouldDeleteUnfinishedCopyWhenRenameCopyFailsWithError() {
			final Evita engine = WarmUpRefusedSchemaPersistenceTest.this.evita;
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(EXTRA).updateVia(session);
				session.createNewEntity(EXTRA, EXTRA_PK).upsertVia(session);
			});
			final List<String> filesBefore = listCollectionDataFileNames();
			final Error failure = new Error("Simulated collection snapshot output error");
			failRenameCopy(engine, failure);

			try (final SettledStateLatch inactive = CatalogUnpublishableBarrierAssertions.subscribeToSettledState(
				engine, TEST_CATALOG, CatalogState.INACTIVE
			)) {
				final Throwable thrown = assertThrows(
					Throwable.class, () -> engine.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false));
					})
				);
				assertSame(failure, getRootCause(thrown));
				inactive.await();
			}

			assertEquals(filesBefore, listCollectionDataFileNames(), "The unfinished copy must be deleted");
		}

		/** Reads the storage service of the test catalog. */
		@Nonnull
		private DefaultCatalogPersistenceService storageOf(@Nonnull Evita engine) {
			final Catalog catalog = (Catalog) engine.getCatalogInstanceOrThrowException(TEST_CATALOG);
			return getNonnullFieldValue(catalog, "persistenceService");
		}

		/**
		 * Makes the copy of the next rename of `extra` throw the given failure after the real rename has created its
		 * destination and the copy has written into it.
		 *
		 * @param engine  the engine whose test catalog holds the published `extra` collection
		 * @param failure the unchecked exception or error the copy throws
		 */
		private void failRenameCopy(@Nonnull Evita engine, @Nonnull Throwable failure) {
			final DefaultCatalogPersistenceService storage = storageOf(engine);
			final Map<CollectionFileReference, DefaultEntityCollectionPersistenceService> collections =
				getNonnullFieldValue(storage, "entityCollectionPersistenceServices");
			final CollectionFileReference source = storage.getCatalogHeader(0L)
				.getEntityTypeFileIndexIfExists(EXTRA).orElseThrow();
			final DefaultEntityCollectionPersistenceService failing = Mockito.spy(
				Objects.requireNonNull(collections.get(source))
			);
			Mockito.doAnswer(invocation -> {
				final CollectionFileReference destination = invocation.getArgument(1);
				final OutputStream output = invocation.getArgument(2);
				assertTrue(Files.exists(destination.toFilePath(storage.getCatalogStoragePath())));
				output.write(1);
				output.flush();
				throw failure;
			}).when(failing).copySnapshotTo(
				Mockito.eq(0L), Mockito.any(CollectionFileReference.class),
				Mockito.any(OutputStream.class), Mockito.isNull()
			);
			collections.put(source, failing);
		}

	}

	/**
	 * Schema changes whose histogram the trigger build at the end of the change refuses, after the change has been
	 * applied to its collections, and the changes beside them that must keep working. The refusal raises the barrier
	 * before the change returns, and the inline flush a collection-level operation runs in the middle of the change
	 * waits while an entity type the change has touched cannot build its triggers, so the refused definition never
	 * reaches the disk. A rename finds the data file of its source through the published catalog header, so a rename
	 * of a collection that waiting flush left unpublished is itself refused before any part of it is applied; the
	 * changes its batch applied before it raise the barrier, and activation loads the last published state.
	 *
	 * Every assertion about what reached the disk reads a reopened catalog, and every reopened catalog must load:
	 * a refused definition on the disk is refused again by the load's own trigger build, which reports the catalog
	 * `CORRUPTED`.
	 */
	@Nested
	@Tag(HISTOGRAM)
	@DisplayName("refused when the expression triggers are built")
	class TriggerBuildRefusal {

		/**
		 * Publishes the brand, the product with its reference to the brand and one entity, and the `extra` collection
		 * with one entity.
		 */
		@BeforeEach
		void defineFixture() {
			WarmUpRefusedSchemaPersistenceTest.this.defineTriggerBuildFixture();
		}

		/**
		 * Proves that a collection created after a refused definition, in the same schema change, does not publish
		 * the refused definition through its inline flush, and is not published itself.
		 */
		@Test
		@DisplayName("should publish neither the refused definition nor a collection created after it")
		void shouldPublishNeitherRefusedDefinitionNorCollectionCreatedAfterIt() {
			// the create flushes inline in warm-up, before the build at the end of the change refuses the histogram
			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, MISSING_ATTRIBUTE),
				new CreateEntitySchemaMutation(CREATED)
			});

			reopenCatalogExpectingItLoads();
			assertFalse(readEntityTypes().contains(CREATED), "The created collection must not have been published");
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a collection created implicitly after a refused definition, by a modification of an entity type
		 * that does not exist yet, does not publish the refused definition through its inline flush.
		 */
		@Test
		@DisplayName("should publish neither the refused definition nor a collection created implicitly after it")
		void shouldPublishNeitherRefusedDefinitionNorCollectionCreatedImplicitlyAfterIt() {
			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, MISSING_ATTRIBUTE),
				new ModifyEntitySchemaMutation(
					IMPLICIT, new ModifyEntitySchemaDescriptionMutation("implicitly created")
				)
			});

			reopenCatalogExpectingItLoads();
			assertFalse(
				readEntityTypes().contains(IMPLICIT), "The implicitly created collection must not be published"
			);
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a removal after a refused definition does not publish the refused definition through its inline
		 * flush, and does not unlink the data file of the removed collection, which the published state still names.
		 */
		@Test
		@DisplayName("should publish neither the refused definition nor a removal after it")
		void shouldPublishNeitherRefusedDefinitionNorRemovalAfterIt() {
			final List<String> dataFilesBefore = listCollectionDataFileNames();

			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, MISSING_ATTRIBUTE),
				new RemoveEntitySchemaMutation(EXTRA)
			});

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().contains(EXTRA), "The removal must not have been published");
			assertTrue(isEntityStored(EXTRA, EXTRA_PK), "The removed collection must keep its published entity");
			assertTrue(
				listCollectionDataFileNames().containsAll(dataFilesBefore),
				() -> "The refused change must not unlink a data file the published state names, but the folder no " +
					"longer holds all of " + dataFilesBefore
			);
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a rename after a refused definition does not publish the refused definition through its inline
		 * flush, and that the published state keeps the collection under its first name.
		 */
		@Test
		@DisplayName("should publish neither the refused definition nor a rename after it")
		void shouldPublishNeitherRefusedDefinitionNorRenameAfterIt() {
			final List<String> dataFilesBefore = listCollectionDataFileNames();

			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, MISSING_ATTRIBUTE),
				new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false)
			});

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(EXTRA), "The collection must keep its published name");
			assertFalse(entityTypes.contains(RENAMED_ONCE), "The rename must not have been published");
			assertTrue(isEntityStored(EXTRA, EXTRA_PK), "The collection must keep its published entity");
			// the rename's storage step wrote the data file of the new name, which nothing publishes; it is inert
			// dead space, so the folder only has to keep every file the published state names
			assertTrue(
				listCollectionDataFileNames().containsAll(dataFilesBefore),
				() -> "The refused change must not unlink a data file the published state names, but the folder no " +
					"longer holds all of " + dataFilesBefore
			);
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a collection created before a refused definition, in the same schema change, is published by
		 * its inline flush. Nothing publishes after the barrier, so finding it on the disk proves the publication
		 * happened mid-change, before the trigger build refused.
		 */
		@Test
		@DisplayName("should publish a collection created before the refused definition, and not the definition")
		void shouldPublishCollectionCreatedBeforeRefusedDefinition() {
			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				new CreateEntitySchemaMutation(CREATED),
				productHistogramReading(session, MISSING_ATTRIBUTE)
			});

			reopenCatalogExpectingItLoads();
			assertTrue(
				readEntityTypes().contains(CREATED),
				"A collection created before the refused definition is published by its own inline flush"
			);
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a refused definition after a catalog mutation whose cascade changed another collection raises
		 * the barrier, so neither the cascade nor the definition is published.
		 */
		@Test
		@DisplayName("should publish neither the refused definition nor a catalog cascade before it")
		void shouldPublishNeitherRefusedDefinitionNorCatalogCascadeBeforeIt() {
			defineGlobalAttributeAdoptedByExtra(false);

			assertTriggerBuildRefusalRaisesTheBarrier(session -> new LocalCatalogSchemaMutation[]{
				new RemoveAttributeSchemaMutation(GLOBAL_ATTRIBUTE),
				productHistogramReading(session, MISSING_ATTRIBUTE)
			});

			reopenCatalogExpectingItLoads();
			WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertTrue(
						session.getCatalogSchema().getAttribute(GLOBAL_ATTRIBUTE).isPresent(),
						"The removal of the global attribute must not have been published"
					);
					assertTrue(
						session.getEntitySchemaOrThrowException(EXTRA).getAttribute(GLOBAL_ATTRIBUTE).isPresent(),
						"The cascade of the removal must not have been published"
					);
				}
			);
			assertFalse(isProductHistogramStored(), "The refused histogram must not have been published");
		}

		/**
		 * Proves that a catalog mutation whose cascade leaves a histogram unbuildable is refused by the trigger build
		 * of the cascade itself, which is applied as a nested schema change, and that the refusal raises the barrier.
		 */
		@Test
		@DisplayName("should not publish a catalog cascade whose own trigger build refuses")
		void shouldNotPublishCatalogCascadeWhoseOwnTriggerBuildRefuses() {
			defineGlobalAttributeAdoptedByExtra(true);

			final InvalidSchemaMutationException exception = assertTriggerBuildRefusalRaisesTheBarrier(
				session -> new LocalCatalogSchemaMutation[]{new RemoveAttributeSchemaMutation(GLOBAL_ATTRIBUTE)}
			);
			final long schemaChangeFrames = Arrays.stream(exception.getStackTrace())
				.filter(frame -> frame.getMethodName().equals("updateSchema") &&
					frame.getClassName().equals("io.evitadb.core.catalog.Catalog"))
				.count();
			assertTrue(
				schemaChangeFrames >= 2,
				() -> "The refusal must come from the nested schema change applying the cascade, but the stack holds " +
					schemaChangeFrames + " schema change frame(s)"
			);

			reopenCatalogExpectingItLoads();
			WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					final EntitySchemaContract extraSchema = session.getEntitySchemaOrThrowException(EXTRA);
					assertTrue(
						extraSchema.getAttribute(GLOBAL_ATTRIBUTE).isPresent(),
						"The cascade of the removal must not have been published"
					);
					assertTrue(
						isHistogramDeclared(extraSchema, REFERENCE_SELF),
						"The histogram the cascade broke must survive as it was published"
					);
				}
			);
		}

		/**
		 * Proves that two collections created in one schema change are both published, and that the session goes on
		 * accepting entity writes.
		 */
		@Test
		@DisplayName("should publish two collections created in one schema change")
		void shouldPublishTwoCollectionsCreatedInOneSchemaChange() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						new CreateEntitySchemaMutation(CREATED),
						new CreateEntitySchemaMutation(SECOND)
					);
					session.upsertEntity(session.createNewEntity(EXTRA, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().containsAll(Set.of(CREATED, SECOND)), "Both collections must be published");
			assertTrue(isEntityStored(EXTRA, LATER_PK), "The entity written after the change must be published");
		}

		/**
		 * Proves that a collection created and renamed in one schema change is published under its new name. The
		 * rename finds the data file of the collection on the published catalog header, so this works only because
		 * the create's inline flush published the collection.
		 */
		@Test
		@DisplayName("should publish a collection created and renamed in one schema change under its new name")
		void shouldPublishCollectionCreatedAndRenamedInOneSchemaChange() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						new CreateEntitySchemaMutation(CREATED),
						new ModifyEntitySchemaNameMutation(CREATED, SECOND, false)
					);
				}
			);

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(SECOND), "The collection must be published under its new name");
			assertFalse(entityTypes.contains(CREATED), "The collection must not be published under its first name");
		}

		/**
		 * Proves that two renames in a row succeed when the first one's inline flush publishes - here forced by a
		 * modification of another collection earlier in the same schema change, because the rename itself gives the
		 * flush no change to detect.
		 */
		@Test
		@DisplayName("should publish two renames in a row when the first one is published")
		void shouldPublishTwoRenamesInARowWhenTheFirstOneIsPublished() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						new ModifyEntitySchemaMutation(
							Entities.BRAND, new ModifyEntitySchemaDescriptionMutation("changed before the renames")
						),
						new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false),
						new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false)
					);
				}
			);

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(RENAMED_TWICE), "The collection must be published under its last name");
			assertFalse(entityTypes.contains(EXTRA), "The collection must not be published under its first name");
			assertFalse(
				entityTypes.contains(RENAMED_ONCE), "The collection must not be published under its interim name"
			);
			assertTrue(isEntityStored(RENAMED_TWICE, EXTRA_PK), "The renamed collection must keep its entity");
		}

		/** If the first rename's inline flush has nothing to publish, the refused second rename raises the barrier. */
		@Test
		@DisplayName("should reload the original name when neither rename was published before refusal")
		void shouldReloadOriginalNameAfterRefusedSecondRename() {
			final InvalidSchemaMutationException refusal =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					WarmUpRefusedSchemaPersistenceTest.this.evita, TEST_CATALOG, InvalidSchemaMutationException.class,
					() -> WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
						session.updateCatalogSchema(
							new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false),
							new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false)
						);
					})
				);
			assertRefusedBeforeTheRename(refusal, RENAMED_ONCE, RENAMED_TWICE);

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(EXTRA));
			assertFalse(entityTypes.contains(RENAMED_ONCE));
			assertFalse(entityTypes.contains(RENAMED_TWICE));
			assertTrue(isEntityStored(EXTRA, EXTRA_PK));
		}

		/**
		 * Proves that a histogram defined before the attribute it reads, in one schema change, is accepted and
		 * published.
		 */
		@Test
		@DisplayName("should publish a histogram defined before the attribute it reads in one schema change")
		void shouldPublishHistogramDefinedBeforeTheAttributeItReads() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						productHistogramReading(session, WEIGHT_ATTRIBUTE),
						brandWeightAttribute(session)
					);
					session.upsertEntity(session.createNewEntity(EXTRA, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(isProductHistogramStored(), "The histogram must be published");
			assertTrue(isBrandWeightStored(), "The attribute the histogram reads must be published");
			assertTrue(isEntityStored(EXTRA, LATER_PK), "The entity written after the change must be published");
		}

		/**
		 * Proves that a collection created while the histogram defined before it cannot be built yet is accepted: the
		 * inline flush of the create waits, and the session close publishes everything once the change is whole.
		 */
		@Test
		@DisplayName("should publish a collection created while a histogram of the same change cannot be built yet")
		void shouldPublishCollectionCreatedWhileHistogramOfTheSameChangeCannotBeBuiltYet() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						productHistogramReading(session, WEIGHT_ATTRIBUTE),
						new CreateEntitySchemaMutation(CREATED),
						brandWeightAttribute(session)
					);
					// accepted, so the change raised no barrier
					session.upsertEntity(session.createNewEntity(EXTRA, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().contains(CREATED), "The created collection must be published by the close");
			assertTrue(isProductHistogramStored(), "The histogram must be published");
			assertTrue(isBrandWeightStored(), "The attribute the histogram reads must be published");
			assertTrue(isEntityStored(EXTRA, LATER_PK), "The entity written after the change must be published");
		}

		/**
		 * Proves that a definition the payload preflight refuses is refused before anything is exchanged, raises no
		 * barrier, and leaves the session usable for a later schema change and entity write.
		 */
		@Test
		@DisplayName("should keep the session usable after a refusal of the payload preflight")
		void shouldKeepSessionUsableAfterPreflightRefusal() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final InvalidSchemaMutationException refusal = assertThrows(
						InvalidSchemaMutationException.class,
						() -> session.defineEntitySchema(PREFLIGHT_OWNER)
							.withoutGeneratedPrimaryKey()
							.withReferenceToEntity(
								REFERENCE_BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
								whichIs -> whichIs.indexedForFilteringAndPartitioning()
									.withAttribute("share", Integer.class, attribute -> attribute.filterable())
									.bucketed(HISTOGRAM_NAME, ExpressionFactory.parse("$reference.attributes['share']"))
									.bucketedPartially(ExpressionFactory.parse("$entity.version >= 3"))
							)
							.updateVia(session)
					);
					assertTrue(
						hasCatalogFrame(refusal, PREFLIGHT_FRAME) && !hasCatalogFrame(refusal, TRIGGER_BUILD_FRAME),
						() -> "The refusal must come from the payload preflight: " + refusal
					);
					// the barrier is raised before a refusal returns, so writes that succeed prove there is none
					session.getEntitySchemaOrThrowException(Entities.BRAND)
						.openForWrite()
						.withDescription("changed after the refusal")
						.updateVia(session);
					session.upsertEntity(session.createNewEntity(EXTRA, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			WarmUpRefusedSchemaPersistenceTest.this.evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertEquals(
						"changed after the refusal",
						session.getEntitySchemaOrThrowException(Entities.BRAND).getDescription(),
						"The schema change after the refusal must be published"
					);
					assertFalse(
						session.getEntitySchemaOrThrowException(PREFLIGHT_OWNER).getReference(REFERENCE_BRAND)
							.isPresent(),
						"The refused reference must not be published"
					);
				}
			);
			assertTrue(isEntityStored(EXTRA, LATER_PK), "The entity written after the refusal must be published");
		}

		/**
		 * Proves that a collection created implicitly by an entity upsert is published with the entity.
		 */
		@Test
		@DisplayName("should publish a collection created implicitly by an entity upsert")
		void shouldPublishCollectionCreatedImplicitlyByEntityUpsert() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.upsertEntity(session.createNewEntity(IMPLICIT, 1).setAttribute(ATTRIBUTE_CODE, "x"));
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().contains(IMPLICIT), "The implicitly created collection must be published");
			assertTrue(isEntityStored(IMPLICIT, 1), "The entity that created the collection must be published");
		}

		/** A skipped create flush leaves the collection unpublished when a later rename refuses. */
		@Test
		@DisplayName("should reload without the new collection after a skipped create flush and a refused rename")
		void shouldReloadWithoutCreatedCollectionAfterRefusedRename() {
			assertRenameRefusalRaisesTheBarrier(CREATED, SECOND, session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, WEIGHT_ATTRIBUTE),
				new CreateEntitySchemaMutation(CREATED),
				brandWeightAttribute(session),
				new ModifyEntitySchemaNameMutation(CREATED, SECOND, false)
			});

			reopenCatalogExpectingItLoads();
			assertFalse(readEntityTypes().contains(CREATED));
			assertFalse(readEntityTypes().contains(SECOND));
			assertFalse(isProductHistogramStored());
			assertFalse(isBrandWeightStored());
			assertTrue(isEntityStored(EXTRA, EXTRA_PK));
			assertFalse(isEntityStored(EXTRA, LATER_PK));
		}

		/** A skipped rename flush leaves the original name published when the second rename refuses. */
		@Test
		@DisplayName("should reload the original name after a skipped flush and a refused second rename")
		void shouldReloadOriginalNameAfterSkippedRenameFlush() {
			assertRenameRefusalRaisesTheBarrier(
				RENAMED_ONCE, RENAMED_TWICE, session -> new LocalCatalogSchemaMutation[]{
					productHistogramReading(session, WEIGHT_ATTRIBUTE),
					new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false),
					brandWeightAttribute(session),
					new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false)
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().contains(EXTRA));
			assertFalse(readEntityTypes().contains(RENAMED_ONCE));
			assertFalse(readEntityTypes().contains(RENAMED_TWICE));
			assertTrue(isEntityStored(EXTRA, EXTRA_PK));
			assertFalse(isEntityStored(EXTRA, LATER_PK));
			assertFalse(isProductHistogramStored());
			assertFalse(isBrandWeightStored());

			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.updateCatalogSchema(
					brandWeightAttribute(session),
					productHistogramReading(session, WEIGHT_ATTRIBUTE),
					new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false),
					new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false)
				);
			});
			reopenCatalogExpectingItLoads();
			assertFalse(readEntityTypes().contains(EXTRA));
			assertFalse(readEntityTypes().contains(RENAMED_ONCE));
			assertTrue(isEntityStored(RENAMED_TWICE, EXTRA_PK), "The corrected replay must publish the renamed entity");
			assertTrue(isProductHistogramStored());
			assertTrue(isBrandWeightStored());
		}

		/** An overwriting rename of an unpublished source preserves the last published target and entity. */
		@Test
		@DisplayName("should reload the published target after an overwriting rename of an unpublished source refuses")
		void shouldReloadPublishedTargetAfterRefusedOverwritingRename() {
			assertRenameRefusalRaisesTheBarrier(CREATED, EXTRA, session -> new LocalCatalogSchemaMutation[]{
				productHistogramReading(session, WEIGHT_ATTRIBUTE),
				new CreateEntitySchemaMutation(CREATED),
				brandWeightAttribute(session),
				new ModifyEntitySchemaNameMutation(CREATED, EXTRA, true)
			});

			reopenCatalogExpectingItLoads();
			assertFalse(readEntityTypes().contains(CREATED));
			assertTrue(readEntityTypes().contains(EXTRA));
			assertTrue(isEntityStored(EXTRA, EXTRA_PK), "The original target keeps its entity");
			assertFalse(isEntityStored(EXTRA, LATER_PK));
			assertFalse(isProductHistogramStored());
		}

		/**
		 * Proves that an overwriting rename of a published collection onto a collection created earlier in the change
		 * and not published yet is accepted: only the source must be on the published catalog header.
		 */
		@Test
		@DisplayName("should accept an overwriting rename of a published collection onto one not published yet")
		void shouldAcceptOverwritingRenameOfPublishedCollectionOntoOneNotPublishedYet() {
			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(
						productHistogramReading(session, WEIGHT_ATTRIBUTE),
						new CreateEntitySchemaMutation(CREATED),
						brandWeightAttribute(session),
						new ModifyEntitySchemaNameMutation(EXTRA, CREATED, true)
					);
					session.upsertEntity(session.createNewEntity(CREATED, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(CREATED), "The renamed collection must be published under the new name");
			assertFalse(entityTypes.contains(EXTRA), "The renamed collection must not be published under its old name");
			assertTrue(isEntityStored(CREATED, EXTRA_PK), "The renamed collection must keep its entity");
			assertTrue(isEntityStored(CREATED, LATER_PK), "The entity written after the change must be published");
			assertTrue(isProductHistogramStored(), "The histogram must be published");
		}

		/** A re-created collection has a different primary key even when it reuses a published name. */
		@Test
		@DisplayName("should reload the published collection when renaming its unpublished replacement is refused")
		void shouldReloadPublishedCollectionAfterRefusedRenameOfReplacement() {
			WarmUpRefusedSchemaPersistenceTest.this.publishRenameOfExtra();
			assertRenameRefusalRaisesTheBarrier(
				RENAMED_ONCE, RENAMED_TWICE, RENAMED_ONCE, session -> new LocalCatalogSchemaMutation[]{
					productHistogramReading(session, WEIGHT_ATTRIBUTE),
					new RemoveEntitySchemaMutation(RENAMED_ONCE),
					new CreateEntitySchemaMutation(RENAMED_ONCE),
					brandWeightAttribute(session),
					new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false)
				}
			);

			reopenCatalogExpectingItLoads();
			assertTrue(readEntityTypes().contains(RENAMED_ONCE));
			assertFalse(readEntityTypes().contains(RENAMED_TWICE));
			assertTrue(isEntityStored(RENAMED_ONCE, EXTRA_PK), "The published collection keeps its entity");
			assertFalse(isEntityStored(RENAMED_ONCE, LATER_PK));
			assertFalse(isProductHistogramStored());
		}

		/**
		 * Proves that a rename of a collection published under the name an earlier rename gave it is accepted: the
		 * published catalog header names that very collection, and the rename keeps its entity.
		 */
		@Test
		@DisplayName("should publish a rename of a collection published under the name an earlier rename gave it")
		void shouldPublishRenameOfCollectionPublishedUnderTheNameAnEarlierRenameGaveIt() {
			WarmUpRefusedSchemaPersistenceTest.this.publishRenameOfExtra();

			WarmUpRefusedSchemaPersistenceTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.updateCatalogSchema(new ModifyEntitySchemaNameMutation(RENAMED_ONCE, RENAMED_TWICE, false));
					session.upsertEntity(session.createNewEntity(RENAMED_TWICE, LATER_PK));
				}
			);

			reopenCatalogExpectingItLoads();
			final Set<String> entityTypes = readEntityTypes();
			assertTrue(entityTypes.contains(RENAMED_TWICE), "The collection must be published under its new name");
			assertFalse(
				entityTypes.contains(RENAMED_ONCE), "The collection must not be published under its previous name"
			);
			assertTrue(isEntityStored(RENAMED_TWICE, EXTRA_PK), "The renamed collection must keep its entity");
			assertTrue(
				isEntityStored(RENAMED_TWICE, LATER_PK), "The entity written after the rename must be published"
			);
		}
	}

	/**
	 * Applies a schema change expected to be refused by the build of its expression triggers, as one call that throws
	 * out of the session, and asserts that the refusal raised the unpublishable barrier.
	 *
	 * @param schemaChange produces the mutations of the schema change from the session it is applied in
	 * @return the refusal; never null
	 */
	@Nonnull
	private InvalidSchemaMutationException assertTriggerBuildRefusalRaisesTheBarrier(
		@Nonnull Function<EvitaSessionContract, LocalCatalogSchemaMutation[]> schemaChange
	) {
		final InvalidSchemaMutationException exception =
			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				this.evita, TEST_CATALOG,
				InvalidSchemaMutationException.class,
				() -> this.evita.updateCatalog(
					TEST_CATALOG,
					session -> {
						session.updateCatalogSchema(schemaChange.apply(session));
					}
				)
			);
		assertTrue(
			exception.getMessage().contains("does not exist on entity type"),
			() -> "The refusal must name the attribute the histogram reads, but was: " + exception.getMessage()
		);
		assertTrue(
			hasCatalogFrame(exception, TRIGGER_BUILD_FRAME) && !hasCatalogFrame(exception, PREFLIGHT_FRAME),
			() -> "The refusal must come from the trigger build at the end of the schema change: " + exception
		);
		return exception;
	}

	/**
	 * Asserts that the refusal is the one of a rename whose source has not been published, which refuses the rename
	 * itself before any part of it is applied. Mutations earlier in the same batch may already have changed
	 * collections; the callers assert the barrier that follows.
	 *
	 * @param refusal the refusal
	 * @param source  the collection the rename renamed
	 * @param target  the name the rename gave it
	 */
	private static void assertRefusedBeforeTheRename(
		@Nonnull InvalidSchemaMutationException refusal, @Nonnull String source, @Nonnull String target
	) {
		final String message = refusal.getMessage();
		assertTrue(
			message.contains("cannot be renamed") && message.contains("`" + source + "`") &&
				message.contains("`" + target + "`"),
			() -> "The refusal must name the unpublished collection and its new name, but was: " + message
		);
	}

	/**
	 * Runs {@link #assertRenameRefusalRaisesTheBarrier(String, String, String, Function)} with the marker entity
	 * written into the `extra` collection.
	 *
	 * @param source       the collection the refused rename renames
	 * @param target       the name the refused rename gives it
	 * @param schemaChange builds the schema batch containing the refused rename
	 */
	private void assertRenameRefusalRaisesTheBarrier(
		@Nonnull String source, @Nonnull String target,
		@Nonnull Function<EvitaSessionContract, LocalCatalogSchemaMutation[]> schemaChange
	) {
		assertRenameRefusalRaisesTheBarrier(source, target, EXTRA, schemaChange);
	}

	/**
	 * Writes a marker entity and applies a schema batch in the same warm-up session, and asserts that a rename in the
	 * batch is refused because its source has not been published and that the refusal raises the barrier, because the
	 * mutations before the rename have already changed collections. The callers assert that the marker entity is not
	 * published.
	 *
	 * @param source       the collection the refused rename renames
	 * @param target       the name the refused rename gives it
	 * @param markerType   the entity type the marker entity is written into
	 * @param schemaChange builds the schema batch containing the refused rename
	 */
	private void assertRenameRefusalRaisesTheBarrier(
		@Nonnull String source, @Nonnull String target, @Nonnull String markerType,
		@Nonnull Function<EvitaSessionContract, LocalCatalogSchemaMutation[]> schemaChange
	) {
		final InvalidSchemaMutationException refusal =
			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				this.evita, TEST_CATALOG, InvalidSchemaMutationException.class,
				() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
					session.upsertEntity(session.createNewEntity(markerType, LATER_PK));
					session.updateCatalogSchema(schemaChange.apply(session));
				})
			);
		assertRefusedBeforeTheRename(refusal, source, target);
	}

	/**
	 * Builds, without applying it, the modification of the product that declares a histogram on its brand reference
	 * whose value is the given attribute of the brand.
	 *
	 * @param session        the session the mutation is built in
	 * @param brandAttribute the attribute of the brand the histogram reads
	 * @return the mutation; never null
	 */
	@Nonnull
	private static ModifyEntitySchemaMutation productHistogramReading(
		@Nonnull EvitaSessionContract session, @Nonnull String brandAttribute
	) {
		return session.getEntitySchemaOrThrowException(Entities.PRODUCT)
			.openForWrite()
			.withReferenceToEntity(
				REFERENCE_BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
				whichIs -> whichIs.indexedForFilteringAndPartitioning()
					.bucketed(
						HISTOGRAM_NAME,
						ExpressionFactory.parse("$reference.referencedEntity?.attributes['" + brandAttribute + "']")
					)
			)
			.toMutation()
			.orElseThrow();
	}

	/**
	 * Builds, without applying it, the modification of the brand that defines the filterable attribute the histogram
	 * of {@link #productHistogramReading} reads.
	 *
	 * @param session the session the mutation is built in
	 * @return the mutation; never null
	 */
	@Nonnull
	private static ModifyEntitySchemaMutation brandWeightAttribute(@Nonnull EvitaSessionContract session) {
		return session.getEntitySchemaOrThrowException(Entities.BRAND)
			.openForWrite()
			.withAttribute(WEIGHT_ATTRIBUTE, Integer.class, AttributeSchemaEditor::filterable)
			.toMutation()
			.orElseThrow();
	}

	/**
	 * Publishes the fixture of {@link TriggerBuildRefusal}: the brand without attributes, the product with a reference
	 * to the brand and one entity, and the `extra` collection with one entity.
	 */
	private void defineTriggerBuildFixture() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.BRAND)
					.withoutGeneratedPrimaryKey()
					.updateVia(session);
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withReferenceToEntity(
						REFERENCE_BRAND, Entities.BRAND, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.indexedForFilteringAndPartitioning()
					)
					.updateVia(session);
				session.defineEntitySchema(EXTRA)
					.withoutGeneratedPrimaryKey()
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(EXTRA, EXTRA_PK));
				session.upsertEntity(session.createNewEntity(Entities.PRODUCT, PUBLISHED_PRODUCT_PK));
			}
		);
	}

	/**
	 * Renames the `extra` collection to `renamedOnce` in a session of its own, after a modification of the brand in
	 * the same schema change, and publishes it: the published catalog header then names `renamedOnce` with the primary
	 * key of the `extra` collection.
	 */
	private void publishRenameOfExtra() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.updateCatalogSchema(
					new ModifyEntitySchemaMutation(
						Entities.BRAND, new ModifyEntitySchemaDescriptionMutation("changed before the rename")
					),
					new ModifyEntitySchemaNameMutation(EXTRA, RENAMED_ONCE, false)
				);
			}
		);
	}

	/**
	 * Publishes a filterable global attribute and lets the `extra` collection adopt it, optionally together with a
	 * reference of `extra` to itself whose histogram reads that attribute of the referenced entity.
	 *
	 * @param withSelfHistogram whether to declare the self reference with the histogram
	 */
	private void defineGlobalAttributeAdoptedByExtra(boolean withSelfHistogram) {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.getCatalogSchema()
					.openForWrite()
					.withAttribute(GLOBAL_ATTRIBUTE, Integer.class, attribute -> attribute.filterable().nullable())
					.updateVia(session);
				final EntitySchemaBuilder extraBuilder = session.getEntitySchemaOrThrowException(EXTRA)
					.openForWrite()
					.withGlobalAttribute(GLOBAL_ATTRIBUTE);
				if (withSelfHistogram) {
					extraBuilder.withReferenceToEntity(
						REFERENCE_SELF, EXTRA, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.indexedForFilteringAndPartitioning()
							.bucketed(
								HISTOGRAM_NAME,
								ExpressionFactory.parse(
									"$reference.referencedEntity?.attributes['" + GLOBAL_ATTRIBUTE + "']"
								)
							)
					);
				}
				extraBuilder.updateVia(session);
			}
		);
	}

	/**
	 * Reopens the catalog and asserts that it loads the last state it published. Nothing a refused trigger build left
	 * behind may reach the disk, where the load's own trigger build would refuse it and report the catalog
	 * `CORRUPTED`.
	 */
	private void reopenCatalogExpectingItLoads() {
		reopenCatalog();
		assertEquals(
			CatalogState.WARMING_UP,
			this.evita.getCatalogState(TEST_CATALOG).orElse(null),
			"The reopened catalog must load the last state it published, never `CORRUPTED`"
		);
	}

	/**
	 * Tells whether the product's brand reference of the open catalog declares the histogram.
	 *
	 * @return true when the histogram is declared
	 */
	private boolean isProductHistogramStored() {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return isHistogramDeclared(session.getEntitySchemaOrThrowException(Entities.PRODUCT), REFERENCE_BRAND);
			}
		);
	}

	/**
	 * Tells whether the given reference of the entity schema declares the histogram in the live scope.
	 *
	 * @param entitySchema  the entity schema
	 * @param referenceName the reference
	 * @return true when the histogram is declared
	 */
	private static boolean isHistogramDeclared(
		@Nonnull EntitySchemaContract entitySchema, @Nonnull String referenceName
	) {
		return entitySchema.getReferenceOrThrowException(referenceName)
			.getAllHistogramIndexDefinitions()
			.getOrDefault(Scope.LIVE, Map.of())
			.containsKey(HISTOGRAM_NAME);
	}

	/**
	 * Tells whether the brand of the open catalog defines the attribute the histogram reads.
	 *
	 * @return true when the attribute is defined
	 */
	private boolean isBrandWeightStored() {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntitySchemaOrThrowException(Entities.BRAND)
					.getAttribute(WEIGHT_ATTRIBUTE)
					.isPresent();
			}
		);
	}

	/**
	 * Tells whether the open catalog holds the entity.
	 *
	 * @param entityType the entity type, which must exist
	 * @param primaryKey the primary key
	 * @return true when the entity is stored
	 */
	private boolean isEntityStored(@Nonnull String entityType, int primaryKey) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntity(entityType, primaryKey).isPresent();
			}
		);
	}

	/**
	 * Defines the product schema with a single `String` attribute that is neither filterable nor unique in any scope,
	 * so that an accelerator declared on it has no filter index to sit on.
	 */
	private void defineProductWithPlainAttribute() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_CODE, String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
			}
		);
	}

	/**
	 * Closes the running instance and opens a fresh one over the same storage directory, returning the product schema
	 * as it was actually read back from disk.
	 *
	 * Reopening is the only honest way to ask what a refused session left behind - the in-memory catalog would answer
	 * for a schema that was never written, and the close is itself the write under test.
	 *
	 * @return the product entity schema of the reopened catalog; never null
	 */
	@Nonnull
	private EntitySchemaContract reopenAndReadSchema() {
		reopenCatalog();
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntitySchemaOrThrowException(Entities.PRODUCT);
			}
		);
	}

	/**
	 * Closes the running instance and opens a fresh one over the same storage directory, so that everything read
	 * afterwards comes from the disk rather than from a catalog that never wrote it.
	 *
	 * Separate from {@link #reopenAndReadSchema()} because a removal has no product schema to read back - the whole
	 * point of the assertion is which collections exist at all.
	 */
	private void reopenCatalog() {
		this.evita.close();
		this.evita = new Evita(configuration());
		// deterministic rather than a wait: the constructor schedules the initial catalog load and this joins the
		// futures it created, so the state read below is the settled one
		this.evita.waitUntilFullyInitialized();
		// a refusal schedules a deactivation, and whether that lands before the close is a race this test must not
		// depend on. When it does land, the INACTIVE state is persisted and the reopened engine leaves the catalog
		// unloaded; when the close wins, the catalog comes back loaded. Both sides read the same bootstrap record -
		// the newest state that reached the disk - which is the state under assertion
		CatalogUnpublishableBarrierAssertions.activateIfDeactivated(this.evita, TEST_CATALOG);
	}

	/**
	 * Reads the entity types the currently open catalog holds.
	 *
	 * @return the entity types; never null
	 */
	@Nonnull
	private Set<String> readEntityTypes() {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			EvitaSessionContract::getAllEntityTypes
		);
	}

	/**
	 * Defines a circular product/category pair: an ordinary managed reference from the product to the category, and a
	 * reflected reference on the category mirroring it back. One entity is written into each, so that both collections
	 * own a data file the assertions below can look for.
	 *
	 * Both directions matter to the tests that use this. Dropping the product leaves the category's reflected
	 * reference without the reference it reflects; dropping the category leaves the product's managed reference
	 * without the entity type it names. Neither half of the pair can be dropped on its own.
	 */
	private void defineInterlinkedProductAndCategory() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.CATEGORY)
					.withoutGeneratedPrimaryKey()
					.updateVia(session);
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withReferenceToEntity(
						REFERENCE_CATEGORY, Entities.CATEGORY, Cardinality.ZERO_OR_ONE,
						ReferenceSchemaEditor::indexedForFilteringAndPartitioning
					)
					.updateVia(session);
			}
		);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.getEntitySchemaOrThrowException(Entities.CATEGORY)
					.openForWrite()
					.withReflectedReferenceToEntity(
						REFERENCE_REFLECTED_PRODUCTS, Entities.PRODUCT, REFERENCE_CATEGORY,
						ReflectedReferenceSchemaEditor::withAttributesInherited
					)
					.updateVia(session);
				session.upsertEntity(session.createNewEntity(Entities.CATEGORY, CATEGORY_PK));
				session.upsertEntity(
					session.createNewEntity(Entities.PRODUCT, PUBLISHED_PRODUCT_PK)
						.setReference(REFERENCE_CATEGORY, CATEGORY_PK)
				);
			}
		);
	}

	/**
	 * Lists the entity-collection data files the catalog folder currently holds, by file name.
	 *
	 * This is the only way to tell a removal that published from one that was refused - both leave the same catalog
	 * behind in memory. A removal does not unlink the collection's data file: the file is still named by the
	 * bootstrap record a reload would follow, so the unlink is parked and released only by the record that supersedes
	 * it ({@code DefaultCatalogPersistenceService#retireDataFile}). A round that never publishes must therefore drop
	 * the retirement, and a round that publishes must honour it.
	 *
	 * @return the data-file names, sorted; never null
	 */
	@Nonnull
	private List<String> listCollectionDataFileNames() {
		try (final Stream<Path> storageContent = Files.walk(this.paths.storage())) {
			return storageContent
				.filter(Files::isRegularFile)
				.map(it -> it.getFileName().toString())
				.filter(it -> it.endsWith(CatalogPersistenceService.ENTITY_COLLECTION_FILE_SUFFIX))
				.sorted()
				.toList();
		} catch (IOException ex) {
			return fail("Catalog storage folder `" + this.paths.storage() + "` could not be listed.", ex);
		}
	}

	/**
	 * Builds the throw-away embedded configuration this test runs against.
	 *
	 * @return the configuration; never null
	 */
	@Nonnull
	private EvitaConfiguration configuration() {
		return newTestEvitaConfigurationBuilder(this.paths).build();
	}

}
