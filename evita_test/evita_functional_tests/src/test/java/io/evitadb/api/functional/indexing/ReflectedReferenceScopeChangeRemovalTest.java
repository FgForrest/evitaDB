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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.util.List;

import static io.evitadb.api.query.QueryConstraints.referenceContentAll;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a scope change combined with removing, inserting or replacing references in one upsert keeps every
 * primary reference and its reflection consistent: both ends share one internal key, pairs the upsert does not touch
 * keep theirs, and self-references and duplicate rows to the same target are reconciled the same way. The same steps
 * split into separate upserts are the control cases.
 *
 * The product fixture indexes both the primary reference (`Product.parameterValues`) and its reflection
 * (`ParameterValue.products`) in LIVE and ARCHIVED, so the relation is maintained across scopes and the reflection
 * follows every change of the primary reference.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Reflected reference removed together with a scope change")
@Tag(CONTRACT)
@Tag(INDEXING)
@Tag(REFERENCE)
class ReflectedReferenceScopeChangeRemovalTest implements EvitaTestSupport {
	/** Collection holding the primary reference in the product fixture. */
	private static final String PRODUCT = "Product";
	/** Collection holding the reflection in the product fixture. */
	private static final String PARAMETER_VALUE = "ParameterValue";
	/** Primary reference on the product. */
	private static final String PRIMARY_REFERENCE = "parameterValues";
	/** Reflected reference on the parameter value. */
	private static final String REFLECTED_REFERENCE = "products";
	/** Product whose references the tests edit. */
	private static final int PRODUCT_PK = 1;
	/** Parameter value of the edited reference. */
	private static final int PARAMETER_VALUE_PK = 10;
	/** Parameter value of the reference no test edits. */
	private static final int OTHER_PARAMETER_VALUE_PK = 11;

	/** Isolated storage and temporary paths for the current case. */
	private TestPaths paths;
	/** Embedded engine serving the current case; replaced when a test reopens it. */
	private Evita evita;

	/**
	 * Starts an isolated embedded engine for the current case.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReflectedReferenceScopeChangeRemovalTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
	}

	/**
	 * Closes the embedded engine and removes the test data.
	 */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** A scope change and a reference removal submitted in one upsert of the product fixture. */
	@Nested
	@DisplayName("Scope change and reference removal in one upsert")
	class SameUpsertTest {
		/**
		 * Seeds the product fixture with both scopes indexed and verifies initial key agreement.
		 */
		@BeforeEach
		void seedProductFixture() {
			defineProductFixture();
		}

		/**
		 * Checks that archiving and removing the reference drops both ends.
		 */
		@Test
		@DisplayName(
			"should remove the reflected reference when the product is archived and loses the reference in one upsert"
		)
		void shouldRemoveReflectedReferenceWhenArchivedAndRemovedInOneUpsert() {
			changeScopeAndRemoveReferenceInOneUpsert(Scope.ARCHIVED);

			assertEquals(List.of(), primaryInternalPks());
			assertEquals(List.of(), reflectedInternalPks());
		}

		/**
		 * Checks that a later insertion assigns the same key at both ends.
		 */
		@Test
		@DisplayName(
			"should keep internal primary keys equal when the reference is inserted again after archiving with removal"
		)
		void shouldKeepInternalPksEqualWhenReferenceIsInsertedAgain() {
			changeScopeAndRemoveReferenceInOneUpsert(Scope.ARCHIVED);
			insertReference();

			assertEquals(1, primaryInternalPks().size());
			assertEquals(primaryInternalPks(), reflectedInternalPks());
		}

		/**
		 * Checks that the reinserted reference and its reflection can be removed.
		 */
		@Test
		@DisplayName(
			"should allow removing the reference again after archiving with removal and re-insert"
		)
		void shouldAllowRemovingReferenceAfterArchivingWithRemovalAndReinsert() {
			changeScopeAndRemoveReferenceInOneUpsert(Scope.ARCHIVED);
			insertReference();

			assertDoesNotThrow(ReflectedReferenceScopeChangeRemovalTest.this::removeReference);
			assertEquals(List.of(), primaryInternalPks());
			assertEquals(List.of(), reflectedInternalPks());
		}

		/**
		 * Checks that restoring with a removal drops both ends and that a later insertion assigns the same key at both
		 * ends.
		 */
		@Test
		@DisplayName(
			"should keep internal primary keys equal when the product is restored and loses the reference in one upsert"
		)
		void shouldKeepInternalPksEqualWhenRestoredAndRemovedInOneUpsert() {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.archiveEntity(PRODUCT, PRODUCT_PK);
				}
			);
			changeScopeAndRemoveReferenceInOneUpsert(Scope.LIVE);

			assertEquals(List.of(), primaryInternalPks());
			assertEquals(List.of(), reflectedInternalPks());

			insertReference();

			assertEquals(1, primaryInternalPks().size());
			assertEquals(primaryInternalPks(), reflectedInternalPks());
		}

		/**
		 * Restores and removes in one upsert, then reinserts in the same live-catalog transaction.
		 */
		@Test
		@DisplayName("should reinsert after restore with removal in the same transaction")
		void shouldReinsertWhenRestoreAndRemovalPrecedeInsertionInOneTransaction() {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.archiveEntity(PRODUCT, PRODUCT_PK);
				session.goLiveAndClose();
			});
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				getProduct(session).openForWrite()
					.setScope(Scope.LIVE)
					.removeReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
				getProduct(session).openForWrite()
					.setReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			});

			assertEquals(1, primaryInternalPks().size());
			assertEquals(primaryInternalPks(), reflectedInternalPks());
		}

		/**
		 * Restores and reinserts together after an earlier archive also removed the reference.
		 */
		@Test
		@DisplayName("should reflect insertion during restore after archiving with removal")
		void shouldInsertReflectionWhenRestoredAfterArchivingWithRemoval() {
			changeScopeAndRemoveReferenceInOneUpsert(Scope.ARCHIVED);
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				getProduct(session).openForWrite()
					.setScope(Scope.LIVE)
					.setReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			});

			assertEquals(1, primaryInternalPks().size());
			assertEquals(primaryInternalPks(), reflectedInternalPks());
		}

		/**
		 * Replaces the stored reference with a newly keyed row while archiving.
		 */
		@Test
		@DisplayName("should replace the reflected reference once when archiving with removal and insertion")
		void shouldReplaceReflectedReferenceWhenArchivedWithRemovalAndInsertion() {
			final List<Integer> originalKeys = primaryInternalPks();
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ReferenceKey originalKey = getProduct(session)
					.getReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK).orElseThrow().getReferenceKey();
				session.upsertEntity(new EntityUpsertMutation(
					PRODUCT, PRODUCT_PK, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(Scope.ARCHIVED),
					new RemoveReferenceMutation(originalKey),
					new InsertReferenceMutation(new ReferenceKey(PRIMARY_REFERENCE, PARAMETER_VALUE_PK, -1))
				));
			});

			final List<Integer> replacementKeys = primaryInternalPks();
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(replacementKeys, reflectedInternalPks());
		}

		/**
		 * Uses the original visibility to remove the dropped row and the new visibility to discard the other mirror.
		 */
		@Test
		@DisplayName("should remove the reflection when archiving leaves the relation outside its indexed scope")
		void shouldRemoveReflectionWhenScopeChangeBreaksVisibility() {
			final String catalog = "liveReflection";
			defineSchemaAndData(catalog, Scope.LIVE);
			assertEquals(1, internalPks(catalog, PARAMETER_VALUE, PARAMETER_VALUE_PK, REFLECTED_REFERENCE, PRODUCT_PK)
				.size());
			final List<Integer> survivingKeys =
				internalPks(catalog, PRODUCT, PRODUCT_PK, PRIMARY_REFERENCE, OTHER_PARAMETER_VALUE_PK);
			assertEquals(1, survivingKeys.size());
			assertEquals(survivingKeys, internalPks(
				catalog, PARAMETER_VALUE, OTHER_PARAMETER_VALUE_PK, REFLECTED_REFERENCE, PRODUCT_PK
			));
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(catalog, session -> {
				getProduct(session).openForWrite()
					.setScope(Scope.ARCHIVED)
					.removeReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			});

			assertEquals(List.of(), internalPks(catalog, PRODUCT, PRODUCT_PK, PRIMARY_REFERENCE, PARAMETER_VALUE_PK));
			assertEquals(List.of(), internalPks(
				catalog, PARAMETER_VALUE, PARAMETER_VALUE_PK, REFLECTED_REFERENCE, PRODUCT_PK
			));
			assertEquals(survivingKeys, internalPks(
				catalog, PRODUCT, PRODUCT_PK, PRIMARY_REFERENCE, OTHER_PARAMETER_VALUE_PK
			));
			assertEquals(List.of(), internalPks(
				catalog, PARAMETER_VALUE, OTHER_PARAMETER_VALUE_PK, REFLECTED_REFERENCE, PRODUCT_PK
			));
		}

		/**
		 * Removes the same relation from the reflected end while that entity changes scope.
		 */
		@Test
		@DisplayName("should remove both ends when archiving the entity that holds the reflection")
		void shouldRemovePrimaryReferenceWhenReflectedEndIsArchivedWithRemoval() {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntity(PARAMETER_VALUE, PARAMETER_VALUE_PK, referenceContentAll()).orElseThrow()
					.openForWrite()
					.setScope(Scope.ARCHIVED)
					.removeReference(REFLECTED_REFERENCE, PRODUCT_PK)
					.upsertVia(session);
			});

			assertEquals(List.of(), primaryInternalPks());
			assertEquals(List.of(), reflectedInternalPks());
		}
	}

	/** The same scope change and reference removal submitted as separate upserts. */
	@Nested
	@DisplayName("Scope change and reference removal in separate upserts (control)")
	class SeparateUpsertsTest {
		/**
		 * Seeds the product fixture with both scopes indexed and verifies initial key agreement.
		 */
		@BeforeEach
		void seedProductFixture() {
			defineProductFixture();
		}

		/**
		 * Checks the equivalent sequence with archiving and removal in separate upserts.
		 */
		@Test
		@DisplayName(
			"should keep internal primary keys equal when archiving and the removal " +
				"are separate upserts in one transaction"
		)
		void shouldKeepInternalPksEqualWhenArchivingAndRemovalAreSeparateUpserts() {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.archiveEntity(PRODUCT, PRODUCT_PK);
					getProduct(session)
						.openForWrite()
						.removeReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
						.upsertVia(session);
				}
			);
			assertEquals(List.of(), reflectedInternalPks());

			insertReference();

			assertEquals(1, primaryInternalPks().size());
			assertEquals(primaryInternalPks(), reflectedInternalPks());
		}
	}

	/**
	 * Scope moves that remove or replace one pair while another pair of the same entity survives, including
	 * self-references and duplicate rows to one target.
	 */
	@Nested
	@DisplayName("Reconciliation with surviving references")
	class SurvivingReferencesTest {
		/** Catalog created for each case of this group. */
		private static final String CATALOG = "survivingReferences";
		/** Collection holding the primary reference. */
		private static final String OWNER = "Owner";
		/** Collection holding the mirror, unless the case uses the owner collection for self-references. */
		private static final String TARGET = "Target";
		/** Primary reference on the owner. */
		private static final String TARGETS = "targets";
		/** Reflected reference on the target. */
		private static final String OWNERS = "owners";
		/** Representative attribute distinguishing duplicate rows to one target in the ranked fixture. */
		private static final String RANK = "rank";
		/** Owner moved by the tests; also the first target of the self-reference fixture. */
		private static final int OWNER_PK = 1;
		/** Target whose pair the tests remove or replace. */
		private static final int TARGET_PK = 2;
		/** Target whose pair survives the upsert. */
		private static final int SURVIVING_TARGET_PK = 3;

		/**
		 * Checks the explicitly removed pair and the surviving pair across all visibility transitions.
		 *
		 * @param sourceScope scope of the owner before the upsert
		 * @param mirrorIndexing indexed scopes of the mirror, or BOTH for both scopes
		 * @param counterpartScope scope shared by the two targets
		 */
		@DisplayName("Removes one pair and reconciles the surviving pair across visibility transitions")
		@ParameterizedTest
		@CsvSource({
			"LIVE, BOTH, LIVE", "ARCHIVED, BOTH, ARCHIVED",
			"LIVE, LIVE, LIVE", "ARCHIVED, LIVE, LIVE",
			"LIVE, ARCHIVED, ARCHIVED", "ARCHIVED, ARCHIVED, ARCHIVED"
		})
		void shouldRemoveOnePairAndReconcileTheSurvivingPair(
			@Nonnull Scope sourceScope,
			@Nonnull String mirrorIndexing,
			@Nonnull Scope counterpartScope
		) {
			final Scope[] indexedScopes = "BOTH".equals(mirrorIndexing) ?
				Scope.values() : new Scope[] {Scope.valueOf(mirrorIndexing)};
			final Scope destinationScope = otherScope(sourceScope);
			seedPairs(TARGET, sourceScope, counterpartScope, indexedScopes);
			final List<Integer> removedKeys = primaryKeys(TARGET_PK);
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, removedKeys.size());
			assertEquals(1, survivingKeys.size());
			final boolean initiallyVisible = List.of(indexedScopes).containsAll(List.of(sourceScope, counterpartScope));
			assertEquals(initiallyVisible ? removedKeys : List.of(), mirrorKeys(TARGET, TARGET_PK));
			assertEquals(initiallyVisible ? survivingKeys : List.of(), mirrorKeys(TARGET, SURVIVING_TARGET_PK));

			moveAndRemove(TARGETS, TARGET_PK, destinationScope);

			assertEquals(List.of(), primaryKeys(TARGET_PK), "removed primary row");
			assertEquals(List.of(), mirrorKeys(TARGET, TARGET_PK), "removed mirror");
			assertEquals(survivingKeys, primaryKeys(SURVIVING_TARGET_PK), "surviving primary row");
			final boolean visible = List.of(indexedScopes).containsAll(List.of(destinationScope, counterpartScope));
			assertEquals(visible ? survivingKeys : List.of(), mirrorKeys(TARGET, SURVIVING_TARGET_PK));
		}

		/**
		 * Checks that a replacement during a move out of the mirror's only indexed scope gives the primary a new key,
		 * keeps the surviving primary, and that scope cleanup removes the old mirror and the surviving pair's mirror.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 */
		@DisplayName("Replaces the primary and drops both mirrors when the move leaves the only indexed scope")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldReplacePrimaryWhenItsMirrorLosesVisibility(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, sourceScope);
			final List<Integer> originalKeys = primaryKeys(TARGET_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(TARGET, TARGET_PK));
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, survivingKeys.size());
			assertEquals(survivingKeys, mirrorKeys(TARGET, SURVIVING_TARGET_PK));

			assertDoesNotThrow(() -> replace(OWNER, OWNER_PK, TARGETS, TARGET_PK, otherScope(sourceScope)));

			final List<Integer> replacementKeys = primaryKeys(TARGET_PK);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(survivingKeys, primaryKeys(SURVIVING_TARGET_PK));
			assertEquals(List.of(), mirrorKeys(TARGET, TARGET_PK), "replacement has no mirror in the destination");
			assertEquals(List.of(), mirrorKeys(TARGET, SURVIVING_TARGET_PK), "surviving pair loses its mirror");
		}

		/**
		 * Checks that scope reconciliation creates the mirror using the replacement primary key.
		 *
		 * @param sourceScope scope from which the owner moves into the indexed scope
		 */
		@DisplayName("Mirrors the replacement primary's key when the move enters the indexed scope")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldReplacePrimaryWhenItsMirrorGainsVisibility(@Nonnull Scope sourceScope) {
			final Scope destinationScope = otherScope(sourceScope);
			seedPairs(TARGET, sourceScope, destinationScope, destinationScope);
			final List<Integer> originalKeys = primaryKeys(TARGET_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(List.of(), mirrorKeys(TARGET, TARGET_PK));

			replace(OWNER, OWNER_PK, TARGETS, TARGET_PK, destinationScope);

			final List<Integer> replacementKeys = primaryKeys(TARGET_PK);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(replacementKeys, mirrorKeys(TARGET, TARGET_PK));
		}

		/**
		 * Checks that explicit removal of a source-only self mirror reaches its primary counterpart.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 */
		@DisplayName("Removes the self primary when its source-only mirror is explicitly removed")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveSelfPrimaryWhenExplicitlyRemovingItsSourceOnlyMirror(@Nonnull Scope sourceScope) {
			seedPairs(OWNER, sourceScope, sourceScope, sourceScope);
			assertSelfPairExists();

			moveAndRemove(OWNERS, OWNER_PK, otherScope(sourceScope));

			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK), "explicitly removed self mirror");
			assertEquals(List.of(), primaryKeys(OWNER_PK), "primary counterpart of explicitly removed self mirror");
			assertEquals(1, primaryKeys(SURVIVING_TARGET_PK).size(), "surviving non-self primary");
			assertEquals(List.of(), mirrorKeys(OWNER, SURVIVING_TARGET_PK), "non-self mirror outside scope");
		}

		/**
		 * Checks that explicit primary removal and loss of visibility remove a source-only self mirror.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 */
		@DisplayName("Removes the source-only self mirror when its primary is explicitly removed")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveSourceOnlySelfMirrorWhenExplicitlyRemovingItsPrimary(@Nonnull Scope sourceScope) {
			seedPairs(OWNER, sourceScope, sourceScope, sourceScope);
			assertSelfPairExists();

			moveAndRemove(TARGETS, OWNER_PK, otherScope(sourceScope));

			assertEquals(List.of(), primaryKeys(OWNER_PK));
			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK));
		}

		/**
		 * Checks that neither end of an explicitly removed self mirror is recreated during the scope move.
		 *
		 * @param sourceScope scope of the owner before the upsert
		 */
		@DisplayName("Removes both ends of a self-reference removed through its mirror")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveBothEndsWhenExplicitlyRemovingASelfMirror(@Nonnull Scope sourceScope) {
			seedPairs(OWNER, sourceScope, sourceScope, Scope.values());
			assertSelfPairExists();
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);

			moveAndRemove(OWNERS, OWNER_PK, otherScope(sourceScope));

			assertEquals(List.of(), primaryKeys(OWNER_PK), "removed self primary");
			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK), "removed self mirror");
			assertSurvivingPair(OWNER, survivingKeys);
		}

		/**
		 * Checks that removing the primary self-reference succeeds and removes its mirror during the scope move.
		 *
		 * @param sourceScope scope of the owner before the upsert
		 */
		@DisplayName("Removes both ends of a self-reference removed through its primary")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveBothEndsWhenExplicitlyRemovingASelfPrimary(@Nonnull Scope sourceScope) {
			seedPairs(OWNER, sourceScope, sourceScope, Scope.values());
			assertSelfPairExists();
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);

			assertDoesNotThrow(() -> moveAndRemove(TARGETS, OWNER_PK, otherScope(sourceScope)));

			assertEquals(List.of(), primaryKeys(OWNER_PK), "removed self primary");
			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK), "removed self mirror");
			assertSurvivingPair(OWNER, survivingKeys);
		}

		/**
		 * Checks that replacing either end preserves one self pair with matching keys.
		 *
		 * @param sourceScope scope of the owner before the upsert
		 * @param replacedReference reference name on the end being replaced
		 */
		@DisplayName("Replaces either end of a self-reference with one pair sharing a new key")
		@ParameterizedTest
		@CsvSource({"LIVE, targets", "ARCHIVED, targets", "LIVE, owners", "ARCHIVED, owners"})
		void shouldReplaceSelfPairWhenBothScopesAreIndexed(
			@Nonnull Scope sourceScope,
			@Nonnull String replacedReference
		) {
			seedPairs(OWNER, sourceScope, sourceScope, Scope.values());
			assertSelfPairExists();
			final List<Integer> originalKeys = primaryKeys(OWNER_PK);

			assertDoesNotThrow(() -> replace(OWNER, OWNER_PK, replacedReference, OWNER_PK, otherScope(sourceScope)));

			final List<Integer> replacementKeys = primaryKeys(OWNER_PK);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys, "new primary must have a new key");
			assertEquals(replacementKeys, mirrorKeys(OWNER, OWNER_PK));
		}

		/**
		 * Checks that replacing a non-self mirror preserves one pair with matching keys.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Replaces a pair through its mirror with one pair sharing a new key")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldReplaceNonSelfPairFromItsMirror(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			final List<Integer> originalKeys = primaryKeys(TARGET_PK);
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(TARGET, TARGET_PK));

			assertDoesNotThrow(() -> replace(TARGET, TARGET_PK, OWNERS, OWNER_PK, otherScope(sourceScope)));

			final List<Integer> currentKeys = primaryKeys(TARGET_PK);
			assertEquals(1, currentKeys.size());
			assertNotEquals(originalKeys, currentKeys);
			assertEquals(currentKeys, mirrorKeys(TARGET, TARGET_PK));
			assertSurvivingPair(TARGET, survivingKeys);
		}

		/**
		 * Reopens the engine after a transactional scope move that replaces a pair through its mirror. The mirror
		 * rekeyed to the replacement primary is what reached the disk, so both ends still agree once the catalog is
		 * loaded again.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Keeps the pair replaced through its mirror in agreement after the engine reopens the catalog")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldKeepPairReplacedFromItsMirrorAfterReopening(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			ReflectedReferenceScopeChangeRemovalTest.this.evita.makeCatalogAlive(CATALOG);
			final List<Integer> originalKeys = primaryKeys(TARGET_PK);
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(TARGET, TARGET_PK));

			replace(TARGET, TARGET_PK, OWNERS, OWNER_PK, otherScope(sourceScope));
			final List<Integer> replacementKeys = primaryKeys(TARGET_PK);
			reopen();

			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(replacementKeys, primaryKeys(TARGET_PK), "replacement primary after reopening");
			assertEquals(replacementKeys, mirrorKeys(TARGET, TARGET_PK), "replacement mirror after reopening");
			assertSurvivingPair(TARGET, survivingKeys);
		}

		/**
		 * Keeps one consistent pair when a raw upsert submits the same concrete primary key again.
		 *
		 * @param sourceScope scope of the original owner and mirror
		 * @param move whether the upsert also changes the owner's scope
		 */
		@DisplayName("Keeps a consistent pair when an unranked primary is reinserted at its submitted key")
		@ParameterizedTest
		@CsvSource({"LIVE,false", "ARCHIVED,false", "LIVE,true", "ARCHIVED,true"})
		void shouldKeepConsistentPairWhenUnrankedPrimaryIsReinserted(@Nonnull Scope sourceScope, boolean move) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			final List<Integer> originalKeys = primaryKeys(TARGET_PK);
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(TARGET, TARGET_PK));

			final Scope destination = move ? otherScope(sourceScope) : sourceScope;
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				final ReferenceKey key = new ReferenceKey(TARGETS, TARGET_PK, originalKeys.getFirst());
				session.upsertEntity(new EntityUpsertMutation(
					OWNER, OWNER_PK, EntityExistence.MUST_EXIST, new SetEntityScopeMutation(destination),
					new RemoveReferenceMutation(key), new InsertReferenceMutation(key)
				));
			});

			final List<Integer> replacementKeys = primaryKeys(TARGET_PK);
			assertEquals(1, replacementKeys.size());
			assertEquals(replacementKeys, mirrorKeys(TARGET, TARGET_PK));
			assertSurvivingPair(TARGET, survivingKeys);
		}

		/**
		 * Removes one pair in a raw upsert that also writes the scope the owner already has: the removal reaches both
		 * ends, the other pair keeps its key and the owner stays in its scope.
		 *
		 * @param sourceScope scope of the owner, written again by the upsert
		 */
		@DisplayName("Removes one pair when the upsert writes the scope the owner already has")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveOnePairWhenTheUpsertWritesTheCurrentScope(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			final List<Integer> removedKeys = primaryKeys(TARGET_PK);
			final List<Integer> survivingKeys = primaryKeys(SURVIVING_TARGET_PK);
			assertEquals(1, removedKeys.size());
			assertEquals(removedKeys, mirrorKeys(TARGET, TARGET_PK));

			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.upsertEntity(new EntityUpsertMutation(
					OWNER, OWNER_PK, EntityExistence.MUST_EXIST, new SetEntityScopeMutation(sourceScope),
					new RemoveReferenceMutation(new ReferenceKey(TARGETS, TARGET_PK, removedKeys.getFirst()))
				));
			});

			assertEquals(List.of(), primaryKeys(TARGET_PK), "removed primary row");
			assertEquals(List.of(), mirrorKeys(TARGET, TARGET_PK), "removed mirror");
			assertSurvivingPair(TARGET, survivingKeys);
			final Scope actualScope = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> { return loadEntity(session, OWNER, OWNER_PK).getScope(); }
			);
			assertEquals(sourceScope, actualScope);
		}

		/**
		 * Rebuilds the mirror of the new self primary when its destination becomes indexed.
		 *
		 * @param sourceScope unindexed starting scope
		 */
		@DisplayName("Builds the mirror of the new self primary when the move enters the indexed scope")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRebuildOnlyTheFreshSelfMirrorOnScopeGain(@Nonnull Scope sourceScope) {
			final Scope destinationScope = otherScope(sourceScope);
			seedPairs(OWNER, sourceScope, destinationScope, destinationScope);
			final List<Integer> originalKeys = primaryKeys(OWNER_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK));

			replace(OWNER, OWNER_PK, TARGETS, OWNER_PK, destinationScope);

			final List<Integer> replacementKeys = primaryKeys(OWNER_PK);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(replacementKeys, mirrorKeys(OWNER, OWNER_PK));
		}

		/**
		 * Retains a fresh primary when a replacement is requested through a mirror that becomes unindexed.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 * @param self whether both ends belong to the same entity
		 */
		@DisplayName("Keeps the new primary when a mirror replaced during the move loses visibility")
		@ParameterizedTest
		@CsvSource({"LIVE, true", "LIVE, false", "ARCHIVED, true", "ARCHIVED, false"})
		void shouldKeepReplacementPrimaryWhenMirrorLosesVisibility(@Nonnull Scope sourceScope, boolean self) {
			final String targetType = self ? OWNER : TARGET;
			final int targetPk = self ? OWNER_PK : TARGET_PK;
			seedPairs(targetType, sourceScope, sourceScope, sourceScope);
			assertMirrorReplacementLosesVisibility(sourceScope, targetType, targetPk);
		}

		/**
		 * Discards the invisible replacement without scheduling an attribute default on its removed mirror.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 * @param self whether both ends belong to the same entity
		 */
		@DisplayName("Discards an invisible replacement mirror without defaulting its local attribute")
		@ParameterizedTest
		@CsvSource({"LIVE, true", "LIVE, false", "ARCHIVED, true", "ARCHIVED, false"})
		void shouldDiscardMirrorWithLocalDefaultWhenItLosesVisibility(@Nonnull Scope sourceScope, boolean self) {
			final String targetType = self ? OWNER : TARGET;
			final int targetPk = self ? OWNER_PK : TARGET_PK;
			seedPairs(targetType, sourceScope, sourceScope, sourceScope);
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.defineEntitySchema(targetType)
					.withReflectedReferenceToEntity(
						OWNERS, OWNER, TARGETS,
						it -> it.withAttribute("label", String.class, attr -> attr.withDefaultValue("local"))
					)
					.updateVia(session);
			});

			assertMirrorReplacementLosesVisibility(sourceScope, targetType, targetPk);
		}

		/**
		 * Replaces the mirror during a move and verifies the surviving primary and the absent mirror.
		 *
		 * @param sourceScope the only scope in which the mirror is indexed
		 * @param targetType collection containing the mirror
		 * @param targetPk primary key of the entity containing the mirror
		 */
		private void assertMirrorReplacementLosesVisibility(
			@Nonnull Scope sourceScope,
			@Nonnull String targetType,
			int targetPk
		) {
			final List<Integer> originalKeys = primaryKeys(targetPk);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(targetType, targetPk));

			replace(targetType, targetPk, OWNERS, OWNER_PK, otherScope(sourceScope));

			final List<Integer> replacementKeys = primaryKeys(targetPk);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(List.of(), mirrorKeys(targetType, targetPk));
		}

		/**
		 * Replaces rank 10 with rank 30 while retaining the exact key of the rank 20 pair.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 * @param self whether both ends belong to the same entity
		 */
		@DisplayName("Replaces one of two ranked mirrors and keeps the other pair's key")
		@ParameterizedTest
		@CsvSource({"LIVE, true", "LIVE, false", "ARCHIVED, true", "ARCHIVED, false"})
		void shouldReplaceOneOfTwoMirrorsToTheSameTarget(@Nonnull Scope sourceScope, boolean self) {
			final String targetType = self ? OWNER : TARGET;
			final int targetPk = self ? OWNER_PK : TARGET_PK;
			seedPairs(targetType, sourceScope, sourceScope, true, Scope.values());
			final List<Integer> originalKeys = primaryKeys(targetPk);
			assertEquals(2, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(targetType, targetPk));
			final int survivingKey = rankedPrimaryKey(targetPk, 20);

			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				final ReferenceKey old = rankedKey(session, targetType, targetPk, OWNERS, OWNER_PK, 10);
				final ReferenceKey replacement = new ReferenceKey(OWNERS, OWNER_PK, -1);
				session.upsertEntity(new EntityUpsertMutation(
					targetType, targetPk, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(otherScope(sourceScope)),
					new RemoveReferenceMutation(old),
					new InsertReferenceMutation(replacement),
					new ReferenceAttributeMutation(replacement, new UpsertAttributeMutation(RANK, 30))
				));
			});

			final List<Integer> replacementKeys = primaryKeys(targetPk);
			assertEquals(2, replacementKeys.size());
			assertEquals(replacementKeys, mirrorKeys(targetType, targetPk));
			assertEquals(List.of(survivingKey), originalKeys.stream().filter(replacementKeys::contains).toList());
			assertEquals(survivingKey, rankedPrimaryKey(targetPk, 20));
			assertNotEquals(survivingKey, rankedPrimaryKey(targetPk, 30));
		}

		/**
		 * Coalesces both explicit replacements and copies the inherited value from the new primary.
		 *
		 * @param sourceScope scope of the owner before the upsert
		 */
		@DisplayName("Replaces both edited self ends with one pair carrying the new primary's value")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldReplaceBothExplicitlyEditedSelfEnds(@Nonnull Scope sourceScope) {
			seedPairs(OWNER, sourceScope, sourceScope, Scope.values());
			assertSelfPairExists();
			final List<Integer> originalKeys = primaryKeys(OWNER_PK);
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.defineEntitySchema(OWNER)
					.withReferenceToEntity(
						TARGETS, OWNER, Cardinality.ZERO_OR_MORE,
						it -> it.withAttribute("label", String.class, attr -> attr.withDefaultValue("fallback"))
					)
					.updateVia(session);
			});

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final SealedEntity owner = loadEntity(session, OWNER, OWNER_PK);
					final ReferenceKey primary = owner.getReference(TARGETS, OWNER_PK).orElseThrow().getReferenceKey();
					final ReferenceKey mirror = owner.getReference(OWNERS, OWNER_PK).orElseThrow().getReferenceKey();
					final ReferenceKey replacement = new ReferenceKey(TARGETS, OWNER_PK, -1);
					session.upsertEntity(new EntityUpsertMutation(
						OWNER, OWNER_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new RemoveReferenceMutation(primary),
						new RemoveReferenceMutation(mirror),
						new InsertReferenceMutation(replacement),
						new InsertReferenceMutation(new ReferenceKey(OWNERS, OWNER_PK, -2)),
						new ReferenceAttributeMutation(replacement, new UpsertAttributeMutation("label", "value"))
					));
				})
			);

			final List<Integer> replacementKeys = primaryKeys(OWNER_PK);
			assertEquals(1, replacementKeys.size());
			assertNotEquals(originalKeys, replacementKeys);
			assertEquals(replacementKeys, mirrorKeys(OWNER, OWNER_PK));
			final String primaryLabel = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> {
					return session.getEntity(OWNER, OWNER_PK, Scope.values(), referenceContentAllWithAttributes())
						.orElseThrow().getReference(TARGETS, OWNER_PK).orElseThrow().getAttribute("label");
				}
			);
			final String mirrorLabel = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> {
					return session.getEntity(OWNER, OWNER_PK, Scope.values(), referenceContentAllWithAttributes())
						.orElseThrow().getReference(OWNERS, OWNER_PK).orElseThrow().getAttribute("label");
				}
			);
			assertEquals("value", primaryLabel);
			assertEquals("value", mirrorLabel);
		}

		/**
		 * Removes the exact old pair after editing its representative value in the same scope change.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Removes the exact old pair after its representative value is edited")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldRemoveCounterpartAfterChangingRepresentativeValueInSameUpsert(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, true, Scope.values());
			final List<Integer> survivingKeys = List.of(rankedPrimaryKey(TARGET_PK, 20));

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final ReferenceKey old = rankedKey(session, OWNER, OWNER_PK, TARGETS, TARGET_PK, 10);
					session.upsertEntity(new EntityUpsertMutation(
						OWNER, OWNER_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new ReferenceAttributeMutation(old, new UpsertAttributeMutation(RANK, 30)),
						new RemoveReferenceMutation(old)
					));
				})
			);

			assertEquals(survivingKeys, primaryKeys(TARGET_PK));
			assertEquals(survivingKeys, mirrorKeys(TARGET, TARGET_PK));
		}

		/**
		 * Replaces a mirror submitted with its retired positive key during a scope move.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Replaces a mirror submitted again with its retired key")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldReplaceMirrorSubmittedWithItsRetiredPositiveKey(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			final List<Integer> before = mirrorKeys(TARGET, TARGET_PK);
			assertEquals(1, before.size());

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final ReferenceKey repeatedKey = new ReferenceKey(OWNERS, OWNER_PK, before.getFirst());
					session.upsertEntity(new EntityUpsertMutation(
						TARGET, TARGET_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new RemoveReferenceMutation(repeatedKey),
						new InsertReferenceMutation(repeatedKey)
					));
				})
			);

			final List<Integer> after = primaryKeys(TARGET_PK);
			assertEquals(1, after.size());
			assertEquals(after, mirrorKeys(TARGET, TARGET_PK));
			assertNotEquals(before, after);
		}

		/**
		 * Moves an unranked mirror holder after inserting and removing a temporary mirror for another owner.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Keeps the existing pair when a mirror for another owner is inserted and removed")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldKeepExistingUnrankedPairWhenATransientMirrorIsInsertedAndRemoved(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, Scope.values());
			final List<Integer> before = primaryKeys(TARGET_PK);
			assertEquals(1, before.size());
			final int otherOwner = 9;
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.createNewEntity(OWNER, otherOwner).setScope(sourceScope).upsertVia(session);
			});

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final ReferenceKey temporary = new ReferenceKey(OWNERS, otherOwner, 343);
					session.upsertEntity(new EntityUpsertMutation(
						TARGET, TARGET_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new InsertReferenceMutation(temporary),
						new RemoveReferenceMutation(temporary)
					));
				})
			);

			assertEquals(before, primaryKeys(TARGET_PK));
			assertEquals(before, mirrorKeys(TARGET, TARGET_PK));
			assertEquals(List.of(), internalPks(CATALOG, OWNER, otherOwner, TARGETS, TARGET_PK));
			assertEquals(List.of(), internalPks(CATALOG, TARGET, TARGET_PK, OWNERS, otherOwner));
			final Scope actualScope = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> { return loadEntity(session, TARGET, TARGET_PK).getScope(); }
			);
			assertEquals(otherScope(sourceScope), actualScope);
		}

		/**
		 * Preserves both ranked pairs when a temporary ranked mirror is inserted and removed during a scope move.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Keeps both ranked pairs when a temporary ranked mirror is inserted and removed")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldKeepExistingPairsWhenATransientMirrorIsInsertedAndRemoved(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, true, Scope.values());
			final List<Integer> before = primaryKeys(TARGET_PK);
			assertEquals(2, before.size());

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final ReferenceKey temporary = new ReferenceKey(OWNERS, OWNER_PK, 343);
					session.upsertEntity(new EntityUpsertMutation(
						TARGET, TARGET_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new InsertReferenceMutation(temporary),
						new ReferenceAttributeMutation(temporary, new UpsertAttributeMutation(RANK, 30)),
						new RemoveReferenceMutation(temporary)
					));
				})
			);

			assertEquals(before, primaryKeys(TARGET_PK));
			assertEquals(before, mirrorKeys(TARGET, TARGET_PK));
			final List<Integer> mirrorRanks = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> {
					return session.getEntity(TARGET, TARGET_PK, Scope.values(), referenceContentAllWithAttributes())
						.orElseThrow().getReferences(OWNERS, OWNER_PK).stream()
						.<Integer>map(ref -> ref.getAttribute(RANK)).sorted().toList();
				}
			);
			assertEquals(List.of(10, 20), mirrorRanks);
		}

		/**
		 * Keeps the edited primary when removing its neighbour and moving beyond both mirrors' visibility.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 */
		@DisplayName("Keeps the edited primary and discards the mirrors when its neighbour is removed")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldDiscardOldMirrorOfEditedSurvivor(@Nonnull Scope sourceScope) {
			seedPairs(TARGET, sourceScope, sourceScope, true, sourceScope);
			final int survivor = rankedPrimaryKey(TARGET_PK, 20);

			assertDoesNotThrow(() ->
				ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
					final ReferenceKey removed = rankedKey(session, OWNER, OWNER_PK, TARGETS, TARGET_PK, 10);
					final ReferenceKey edited = rankedKey(session, OWNER, OWNER_PK, TARGETS, TARGET_PK, 20);
					session.upsertEntity(new EntityUpsertMutation(
						OWNER, OWNER_PK, EntityExistence.MUST_EXIST,
						new SetEntityScopeMutation(otherScope(sourceScope)),
						new RemoveReferenceMutation(removed),
						new ReferenceAttributeMutation(edited, new UpsertAttributeMutation(RANK, 30))
					));
				})
			);

			assertEquals(List.of(survivor), primaryKeys(TARGET_PK));
			assertEquals(survivor, rankedPrimaryKey(TARGET_PK, 30));
			assertEquals(List.of(), mirrorKeys(TARGET, TARGET_PK));
		}

		/**
		 * Removes only one of two mirrors to the same target during a scope move.
		 *
		 * @param sourceScope scope of both entities before the upsert
		 * @param self whether both ends belong to the same entity
		 */
		@DisplayName("Removes only one of two rows to the same target")
		@ParameterizedTest
		@CsvSource({"LIVE, true", "LIVE, false", "ARCHIVED, true", "ARCHIVED, false"})
		void shouldPreserveTheSecondRowToTheSameTarget(@Nonnull Scope sourceScope, boolean self) {
			final String targetType = self ? OWNER : TARGET;
			final int targetPk = self ? OWNER_PK : TARGET_PK;
			seedPairs(targetType, sourceScope, sourceScope, true, Scope.values());
			final List<Integer> survivingKeys = List.of(rankedPrimaryKey(targetPk, 20));

			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				final ReferenceKey old = rankedKey(session, targetType, targetPk, OWNERS, OWNER_PK, 10);
				session.upsertEntity(new EntityUpsertMutation(
					targetType, targetPk, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(otherScope(sourceScope)), new RemoveReferenceMutation(old)
				));
			});

			assertEquals(survivingKeys, primaryKeys(targetPk));
			assertEquals(survivingKeys, mirrorKeys(targetType, targetPk));
		}

		/**
		 * Recreates only the surviving mirror when the self-reference becomes visible.
		 *
		 * @param sourceScope unindexed starting scope
		 */
		@DisplayName("Recreates only the surviving self mirror when the move enters the indexed scope")
		@ParameterizedTest
		@EnumSource(Scope.class)
		void shouldKeepTheOtherSelfRowWhenItGainsVisibility(@Nonnull Scope sourceScope) {
			final Scope destinationScope = otherScope(sourceScope);
			seedPairs(OWNER, sourceScope, destinationScope, true, destinationScope);
			final List<Integer> survivingKeys = List.of(rankedPrimaryKey(OWNER_PK, 20));
			assertEquals(List.of(), mirrorKeys(OWNER, OWNER_PK));

			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				final ReferenceKey old = rankedKey(session, OWNER, OWNER_PK, TARGETS, OWNER_PK, 10);
				session.upsertEntity(new EntityUpsertMutation(
					OWNER, OWNER_PK, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(destinationScope), new RemoveReferenceMutation(old)
				));
			});

			assertEquals(survivingKeys, primaryKeys(OWNER_PK));
			assertEquals(survivingKeys, mirrorKeys(OWNER, OWNER_PK));
		}

		/**
		 * Checks that deleting the owner removes incoming and outgoing counterpart rows on surviving entities.
		 */
		@DisplayName("Removes incoming and outgoing counterparts when deleting a self-referencing entity")
		@Test
		void shouldRemoveCounterpartsWhenDeletingAnEntityWithASelfReference() {
			seedPairs(OWNER, Scope.LIVE, Scope.LIVE, Scope.values());
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				loadEntity(session, OWNER, OWNER_PK).openForWrite().setReference(TARGETS, TARGET_PK).upsertVia(session);
				loadEntity(session, OWNER, TARGET_PK).openForWrite().setReference(TARGETS, OWNER_PK).upsertVia(session);
			});
			assertEquals(1, mirrorKeys(OWNER, TARGET_PK).size());
			assertEquals(1, internalPks(CATALOG, OWNER, TARGET_PK, TARGETS, OWNER_PK).size());
			assertEquals(1, mirrorKeys(OWNER, SURVIVING_TARGET_PK).size());

			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.deleteEntity(OWNER, OWNER_PK);
			});

			assertEquals(List.of(), internalPks(CATALOG, OWNER, TARGET_PK, TARGETS, OWNER_PK));
			assertEquals(List.of(), mirrorKeys(OWNER, TARGET_PK));
			assertEquals(List.of(), mirrorKeys(OWNER, SURVIVING_TARGET_PK));
			final boolean deleted = ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> {
					return session.getEntity(OWNER, OWNER_PK, Scope.values(), referenceContentAll()).isEmpty();
				}
			);
			assertTrue(deleted);
		}

		/**
		 * Seeds two pairs, using the owner itself as the first target when both schemas share a collection.
		 *
		 * @param targetType collection containing the targets
		 * @param ownerScope initial scope of the owner
		 * @param targetScope scope of the non-self targets
		 * @param mirrorScopes scopes in which the mirror is indexed
		 */
		private void seedPairs(
			@Nonnull String targetType,
			@Nonnull Scope ownerScope,
			@Nonnull Scope targetScope,
			@Nonnull Scope... mirrorScopes
		) {
			seedPairs(targetType, ownerScope, targetScope, false, mirrorScopes);
		}

		/**
		 * Seeds the reference pairs, with two differently ranked rows to the first target in the ranked fixture.
		 *
		 * @param targetType collection containing the targets
		 * @param ownerScope initial scope of the owner
		 * @param targetScope scope of the non-self targets
		 * @param ranked whether the reference allows duplicate targets and has a representative rank
		 * @param mirrorScopes scopes in which the mirror is indexed
		 */
		private void seedPairs(
			@Nonnull String targetType,
			@Nonnull Scope ownerScope,
			@Nonnull Scope targetScope,
			boolean ranked,
			@Nonnull Scope... mirrorScopes
		) {
			final Cardinality cardinality =
				ranked ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE;
			ReflectedReferenceScopeChangeRemovalTest.this.evita.defineCatalog(CATALOG);
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.defineEntitySchema(targetType).withoutGeneratedPrimaryKey().updateVia(session);
				session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey()
					.withReferenceToEntity(
						TARGETS, targetType, cardinality, it -> {
							it.indexedForFilteringInScope(Scope.values());
							if (ranked) {
								it.withAttribute(RANK, Integer.class, attr -> attr.filterable().representative());
							}
						}
					)
					.updateVia(session);
				session.defineEntitySchema(targetType).withoutGeneratedPrimaryKey()
					.withReflectedReferenceToEntity(
						OWNERS, OWNER, TARGETS,
						it -> it.withCardinality(cardinality).withAttributesInherited()
							.indexedForFilteringInScope(mirrorScopes)
					)
					.updateVia(session);
			});
			final int firstTarget = OWNER.equals(targetType) ? OWNER_PK : TARGET_PK;
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				session.createNewEntity(targetType, TARGET_PK).setScope(targetScope).upsertVia(session);
				session.createNewEntity(targetType, SURVIVING_TARGET_PK).setScope(targetScope).upsertVia(session);
				session.createNewEntity(OWNER, OWNER_PK).setScope(ownerScope).upsertVia(session);
				final EntityBuilder owner = loadEntity(session, OWNER, OWNER_PK).openForWrite();
				if (ranked) {
					owner.setOrUpdateReference(TARGETS, firstTarget, ref -> false, ref -> ref.setAttribute(RANK, 10));
					owner.setOrUpdateReference(TARGETS, firstTarget, ref -> false, ref -> ref.setAttribute(RANK, 20));
					owner.setOrUpdateReference(
						TARGETS, SURVIVING_TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, 50)
					);
				} else {
					owner.setReference(TARGETS, firstTarget).setReference(TARGETS, SURVIVING_TARGET_PK);
				}
				owner.upsertVia(session);
			});
		}

		/**
		 * Changes the owner's scope and removes the selected reference in a single upsert.
		 *
		 * @param referenceName name of the reference being removed
		 * @param targetPk primary key at the other end
		 * @param destinationScope new scope of the owner
		 */
		private void moveAndRemove(@Nonnull String referenceName, int targetPk, @Nonnull Scope destinationScope) {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				loadEntity(session, OWNER, OWNER_PK).openForWrite()
					.setScope(destinationScope)
					.removeReference(referenceName, targetPk)
					.upsertVia(session);
			});
		}

		/**
		 * Sends both removal and insertion explicitly so the entity editor cannot fold them into one edit.
		 *
		 * @param entityType collection of the entity being moved
		 * @param entityPk primary key of the entity being moved
		 * @param referenceName name of the reference being replaced
		 * @param targetPk primary key at the other end
		 * @param destinationScope new scope of the entity
		 */
		private void replace(
			@Nonnull String entityType,
			int entityPk,
			@Nonnull String referenceName,
			int targetPk,
			@Nonnull Scope destinationScope
		) {
			ReflectedReferenceScopeChangeRemovalTest.this.evita.updateCatalog(CATALOG, session -> {
				final ReferenceKey originalKey = loadEntity(session, entityType, entityPk)
					.getReference(referenceName, targetPk).orElseThrow().getReferenceKey();
				session.upsertEntity(new EntityUpsertMutation(
					entityType, entityPk, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(destinationScope),
					new RemoveReferenceMutation(originalKey),
					new InsertReferenceMutation(new ReferenceKey(referenceName, targetPk, -1))
				));
			});
		}

		/**
		 * Verifies that the second target retains the same single pair.
		 *
		 * @param targetType collection containing the second target
		 * @param expectedKeys primary key of the pair before the upsert
		 */
		private void assertSurvivingPair(@Nonnull String targetType, @Nonnull List<Integer> expectedKeys) {
			assertEquals(1, expectedKeys.size());
			assertEquals(expectedKeys, primaryKeys(SURVIVING_TARGET_PK));
			assertEquals(expectedKeys, mirrorKeys(targetType, SURVIVING_TARGET_PK));
		}

		/**
		 * @param targetPk primary key of the referenced entity
		 * @param rank representative value identifying the row
		 * @return the row's internal key
		 */
		private int rankedPrimaryKey(int targetPk, int rank) {
			return ReflectedReferenceScopeChangeRemovalTest.this.evita.queryCatalog(
				CATALOG, session -> {
					return rankedKey(session, OWNER, OWNER_PK, TARGETS, targetPk, rank).internalPrimaryKey();
				}
			);
		}

		/**
		 * @param session session used to fetch the entity
		 * @param type collection holding the reference
		 * @param entityPk primary key of the entity holding the reference
		 * @param name reference name
		 * @param targetPk primary key of the entity at the other end
		 * @param rank representative value identifying the row
		 * @return the full key of the ranked row
		 */
		@Nonnull
		private static ReferenceKey rankedKey(
			@Nonnull EvitaSessionContract session,
			@Nonnull String type,
			int entityPk,
			@Nonnull String name,
			int targetPk,
			int rank
		) {
			return session.getEntity(type, entityPk, Scope.values(), referenceContentAllWithAttributes()).orElseThrow()
				.getReferences(name, targetPk).stream()
				.filter(ref -> Integer.valueOf(rank).equals(ref.getAttribute(RANK)))
				.findFirst().orElseThrow().getReferenceKey();
		}

		/**
		 * Verifies that there is exactly one self-reference and its mirror shares its key.
		 */
		private void assertSelfPairExists() {
			final List<Integer> originalKeys = primaryKeys(OWNER_PK);
			assertEquals(1, originalKeys.size());
			assertEquals(originalKeys, mirrorKeys(OWNER, OWNER_PK));
		}

		/**
		 * @param targetPk primary key of the referenced entity
		 * @return internal keys of the owner's primary references to that entity
		 */
		@Nonnull
		private List<Integer> primaryKeys(int targetPk) {
			return internalPks(CATALOG, OWNER, OWNER_PK, TARGETS, targetPk);
		}

		/**
		 * @param targetType collection of the entity holding the mirror
		 * @param targetPk primary key of the entity holding the mirror
		 * @return internal keys of the target's mirrors of the owner's reference
		 */
		@Nonnull
		private List<Integer> mirrorKeys(@Nonnull String targetType, int targetPk) {
			return internalPks(CATALOG, targetType, targetPk, OWNERS, OWNER_PK);
		}

		/**
		 * @param session session used to fetch the entity
		 * @param entityType collection of the entity
		 * @param entityPk primary key of the entity
		 * @return the entity with all its references in either scope
		 */
		@Nonnull
		private static SealedEntity loadEntity(
			@Nonnull EvitaSessionContract session,
			@Nonnull String entityType,
			int entityPk
		) {
			return session.getEntity(entityType, entityPk, Scope.values(), referenceContentAll()).orElseThrow();
		}

		/**
		 * @param scope current entity scope
		 * @return the other entity scope
		 */
		@Nonnull
		private static Scope otherScope(@Nonnull Scope scope) {
			return scope == Scope.LIVE ? Scope.ARCHIVED : Scope.LIVE;
		}
	}

	/**
	 * Seeds the product fixture with both ends indexed in both scopes and verifies its reference pair.
	 */
	private void defineProductFixture() {
		defineSchemaAndData(TEST_CATALOG, Scope.LIVE, Scope.ARCHIVED);
		assertEquals(1, primaryInternalPks().size());
		assertEquals(primaryInternalPks(), reflectedInternalPks());
	}

	/**
	 * Creates `Product` 1 referencing `ParameterValue` 10 and 11. Both ends are indexed in the supplied scopes.
	 *
	 * @param catalog name of the catalog to create
	 * @param scopes scopes in which to index both ends
	 */
	private void defineSchemaAndData(@Nonnull String catalog, @Nonnull Scope... scopes) {
		this.evita.defineCatalog(catalog);
		this.evita.updateCatalog(
			catalog,
			session -> {
				session.defineEntitySchema(PARAMETER_VALUE)
					.withoutGeneratedPrimaryKey()
					.withReflectedReferenceToEntity(
						REFLECTED_REFERENCE, PRODUCT, PRIMARY_REFERENCE,
						whichIs -> whichIs.indexedInScope(scopes)
					)
					.updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withReferenceToEntity(
						PRIMARY_REFERENCE, PARAMETER_VALUE, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs.indexedInScope(scopes)
					)
					.updateVia(session);
			}
		);
		this.evita.updateCatalog(
			catalog,
			session -> {
				session.createNewEntity(PARAMETER_VALUE, PARAMETER_VALUE_PK).upsertVia(session);
				session.createNewEntity(PARAMETER_VALUE, OTHER_PARAMETER_VALUE_PK).upsertVia(session);
				// the second reference keeps the product's internal key sequence above the removed key, so a re-insert
				// gets a different internal key than the removed reference had, as on entities with more references
				session.createNewEntity(PRODUCT, PRODUCT_PK)
					.setReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.setReference(PRIMARY_REFERENCE, OTHER_PARAMETER_VALUE_PK)
					.upsertVia(session);
			}
		);
	}

	/**
	 * Changes the product's scope and removes its reference in a single upsert - the shape a client produces when one
	 * edit of the product both archives (or restores) it and drops one of its parameter values.
	 *
	 * @param targetScope scope to assign to the product
	 */
	private void changeScopeAndRemoveReferenceInOneUpsert(@Nonnull Scope targetScope) {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				getProduct(session)
					.openForWrite()
					.setScope(targetScope)
					.removeReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			}
		);
	}

	/**
	 * Closes the engine and opens a new one over the same storage. The new engine replaces the old one, so
	 * {@link #tearDown()} closes it.
	 */
	private void reopen() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Inserts the tested reference in a separate upsert.
	 */
	private void insertReference() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				getProduct(session)
					.openForWrite()
					.setReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			}
		);
	}

	/**
	 * Removes the tested reference in a separate upsert.
	 */
	private void removeReference() {
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				getProduct(session)
					.openForWrite()
					.removeReference(PRIMARY_REFERENCE, PARAMETER_VALUE_PK)
					.upsertVia(session);
			}
		);
	}

	/**
	 * Loads the product and its references in either scope.
	 *
	 * @param session session used to fetch the product
	 * @return the product including its references
	 */
	@Nonnull
	private static SealedEntity getProduct(@Nonnull EvitaSessionContract session) {
		return session.getEntity(PRODUCT, PRODUCT_PK, Scope.values(), referenceContentAll()).orElseThrow();
	}

	/**
	 * @return internal primary keys of the product's references to the parameter value
	 */
	@Nonnull
	private List<Integer> primaryInternalPks() {
		return internalPks(TEST_CATALOG, PRODUCT, PRODUCT_PK, PRIMARY_REFERENCE, PARAMETER_VALUE_PK);
	}

	/**
	 * @return internal primary keys of the parameter value's reflected references to the product
	 */
	@Nonnull
	private List<Integer> reflectedInternalPks() {
		return internalPks(TEST_CATALOG, PARAMETER_VALUE, PARAMETER_VALUE_PK, REFLECTED_REFERENCE, PRODUCT_PK);
	}

	/**
	 * Reads matching references regardless of the entity's scope.
	 *
	 * @param catalog name of the catalog holding the entity
	 * @param entityType type of the entity that holds the references
	 * @param primaryKey primary key of the entity that holds the references
	 * @param referenceName name of the reference to read
	 * @param referencedPrimaryKey primary key at the other end of the reference
	 * @return the internal primary keys of matching references
	 */
	@Nonnull
	private List<Integer> internalPks(
		@Nonnull String catalog,
		@Nonnull String entityType,
		int primaryKey,
		@Nonnull String referenceName,
		int referencedPrimaryKey
	) {
		return this.evita.queryCatalog(
			catalog,
			session -> {
				return session.getEntity(entityType, primaryKey, Scope.values(), referenceContentAll())
					.orElseThrow()
					.getReferences(referenceName)
					.stream()
					.filter(it -> it.getReferencedPrimaryKey() == referencedPrimaryKey)
					.map(ReferenceContract::getReferenceKey)
					.map(it -> it.internalPrimaryKey())
					.toList();
			}
		);
	}
}
