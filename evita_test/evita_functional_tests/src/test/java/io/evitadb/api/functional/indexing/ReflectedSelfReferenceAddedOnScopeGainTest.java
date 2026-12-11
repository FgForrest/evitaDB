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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static io.evitadb.utils.Functions.alwaysFalse;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that primary references and their mirrors share one internal key, with mirrors present exactly in the
 * scopes that index them, when an upsert moves or creates an entity holding either end. Most cases write rows in
 * that same upsert, which are only staged, not stored, when their mirrors are built.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Reflected reference pairing across scope changes and entity creation")
@Tag(INDEXING)
@Tag(REFERENCE)
class ReflectedSelfReferenceAddedOnScopeGainTest implements EvitaTestSupport {
	private static final String NODE = "Node";
	private static final String PEER = "Peer";
	private static final String LINKS = "links";
	private static final String MIRRORS = "mirrors";
	private static final String RANK = "rank";
	private static final String LABEL = "label";
	private static final int OWNER = 1;
	private static final int TARGET = 2;
	private static final int OTHER = 3;
	private static final Set<Integer> SEEDED_RANKS = Set.of(10, 20);
	private static final Set<Integer> ALL_RANKS = Set.of(10, 20, 30);

	private TestPaths paths;
	private Evita evita;

	/**
	 * Starts an embedded engine and creates an empty catalog in fresh test folders.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReflectedSelfReferenceAddedOnScopeGainTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Closes the engine and removes its test folders.
	 */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Writes a self-reference in the same upsert that changes the owner's scope.
	 */
	@Nested
	@DisplayName("Self-reference and scope change in one upsert")
	class SameUpsertTest {
		/**
		 * Moves a node into the mirrors' indexed scope and appends a self-reference through its builder.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors all three ranked rows after a builder upsert")
		void shouldMirrorSelfReferenceAddedWhileGainingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, destination);
			moveAndAddRankedSelfReference(destination);

			assertMirrorsSurviveReopen(NODE, OWNER, destination, ALL_RANKS);
		}

		/**
		 * Moves a node and inserts a ranked self-reference in a single raw mutation batch.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors all three ranked rows after a raw upsert")
		void shouldMirrorSelfReferenceAddedByRawUpsertWhileGainingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, destination);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final ReferenceKey inserted = new ReferenceKey(LINKS, OWNER, -1);
				session.upsertEntity(new EntityUpsertMutation(
					NODE, OWNER, EntityExistence.MUST_EXIST,
					new SetEntityScopeMutation(destination),
					new InsertReferenceMutation(inserted),
					new ReferenceAttributeMutation(inserted, new UpsertAttributeMutation(RANK, 30))
				));
			});

			assertMirrorsSurviveReopen(NODE, OWNER, destination, ALL_RANKS);
		}

		/**
		 * Moves a node and adds a third ranked self-reference while mirrors remain indexed.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors all three ranked rows when both scopes index mirrors")
		void shouldMirrorSelfReferenceAddedWhileKeepingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, Scope.values());
			moveAndAddRankedSelfReference(destination);

			assertMirrorsSurviveReopen(NODE, OWNER, destination, ALL_RANKS);
		}

		/**
		 * Moves a node out of the mirrors' indexed scope while adding a third ranked self-reference.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Keeps all three ranked primary rows and drops their mirrors on scope loss")
		void shouldKeepPrimarySelfReferencesWhenAddingOneWhileLosingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, source);
			moveAndAddRankedSelfReference(destination);

			assertMirrorsDroppedSurviveReopen(destination, ALL_RANKS);
		}

		/**
		 * Adds the first self-reference while moving to the only scope that indexes its mirror.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors the first non-duplicate row on scope gain")
		void shouldMirrorFirstNonDuplicateSelfReferenceWhileGainingMirrorScope(@Nonnull Scope source) {
			assertSingleSelfMirrorAfterMove(source, other(source));
		}

		/**
		 * Adds the first self-reference while moving between two scopes that index its mirror.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors the first non-duplicate row when both scopes index mirrors")
		void shouldMirrorFirstNonDuplicateSelfReferenceWhileKeepingMirrorScope(@Nonnull Scope source) {
			assertSingleSelfMirrorAfterMove(source, Scope.values());
		}

		/**
		 * Moves a node between two scopes that index mirrors while editing a non-representative attribute of one of
		 * its ranked self-references.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Carries an attribute edit of a ranked row to its surviving self-mirror")
		void shouldPropagateSelfReferenceAttributeEditWhileKeepingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, Scope.values());

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OWNER).openForWrite()
					.setScope(destination)
					.setOrUpdateReference(
						LINKS, OWNER,
						ref -> Integer.valueOf(10).equals(ref.getAttribute(RANK, Integer.class)),
						ref -> ref.setAttribute(LABEL, "edited")
					)
					.upsertVia(session);
			});

			assertMirrorsSurviveReopen(NODE, OWNER, destination, SEEDED_RANKS);
			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = fetch(session, NODE, OWNER);
				assertEquals("edited", labelOf(owner, LINKS, 10), "label of the edited row");
				assertEquals("edited", labelOf(owner, MIRRORS, 10), "label of the edited row's mirror");
				assertNull(labelOf(owner, MIRRORS, 20), "label of the untouched row's mirror");
			});
		}

		/**
		 * Moves a node between two scopes that index mirrors while writing a new ranked self-reference through its
		 * mirror.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Creates the primary row of a ranked self-mirror written while both scopes index mirrors")
		void shouldCreatePrimaryOfSelfMirrorAddedWhileKeepingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, Scope.values());

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OWNER).openForWrite()
					.setScope(destination)
					.setOrUpdateReference(MIRRORS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 40))
					.upsertVia(session);
			});

			assertMirrorsSurviveReopen(NODE, OWNER, destination, Set.of(10, 20, 40));
		}
	}

	/**
	 * Writes a mirror on an entity whose target's partitions also list the mirrors of other entities.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Mirror written without a scope change")
	class SameScopeMirrorWriteTest {
		/**
		 * Lets the other node write a second mirror to the owner, whose ranked self-mirrors share the target.
		 *
		 * @param scope scope in which both nodes live
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Creates the primary row of a mirror written beside other holders of the same target")
		void shouldCreatePrimaryOfMirrorWrittenBesideOtherHoldersOfTheSameTarget(@Nonnull Scope scope) {
			seed(true, scope, scope, Scope.values());

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OTHER).openForWrite()
					.setOrUpdateReference(MIRRORS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 60))
					.upsertVia(session);
			});

			final Map<Integer, Integer> pairs = assertMirrorWrittenByOther(scope);
			reopen();
			assertEquals(pairs, assertMirrorWrittenByOther(scope), "reference keys after reopening");
		}
	}

	/**
	 * Generates two missing primary references from mirrors written in one upsert.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Multiple mirrors waiting for primary key assignment")
	class MultiplePendingMirrorsTest {
		/**
		 * Writes two ranked mirrors to the same owner without changing scope.
		 *
		 * @param scope scope in which the entities live
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Pairs two new ranks with one owner in the same scope")
		void shouldPairTwoNewMirrorsWithOneOwnerInSameScope(@Nonnull Scope scope) {
			seed(true, scope, scope, Scope.values());
			createMirrorHolder(scope);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				upsertRankedMirrors(session, fetch(session, NODE, TARGET).openForWrite(), OWNER);
			});

			assertPairsSurviveReopen(scope, Map.of(OWNER, Map.of(60, "first", 70, "second")));
		}

		/**
		 * Writes one new mirror to each of two owners in a single upsert.
		 *
		 * @param scope scope in which the entities live
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Pairs new mirrors with two different owners in the same scope")
		void shouldPairNewMirrorsWithTwoOwnersInSameScope(@Nonnull Scope scope) {
			seed(true, scope, scope, Scope.values());
			createMirrorHolder(scope);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				upsertRankedMirrors(session, fetch(session, NODE, TARGET).openForWrite(), OTHER);
			});

			assertPairsSurviveReopen(scope, Map.of(OWNER, Map.of(60, "first"), OTHER, Map.of(70, "second")));
		}

		/**
		 * Creates a holder with two ranked mirrors to an existing owner.
		 *
		 * @param scope scope in which the holder is created
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Pairs two new mirrors on a newly created entity")
		void shouldPairTwoNewMirrorsWhenCreatingTheirHolder(@Nonnull Scope scope) {
			seed(true, scope, scope, Scope.values());

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				upsertRankedMirrors(session, session.createNewEntity(NODE, TARGET).setScope(scope), OWNER);
			});

			assertPairsSurviveReopen(scope, Map.of(OWNER, Map.of(60, "first", 70, "second")));
		}

		/**
		 * Moves the holder and writes two ranked mirrors to an owner already in the destination scope.
		 *
		 * @param source scope in which the holder starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Pairs two new mirrors written during a scope move")
		void shouldPairTwoNewMirrorsWhenMovingTheirHolder(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, destination, source, Scope.values());
			createMirrorHolder(source);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder holder = fetch(session, NODE, TARGET).openForWrite().setScope(destination);
				upsertRankedMirrors(session, holder, OWNER);
			});

			assertPairsSurviveReopen(destination, Map.of(OWNER, Map.of(60, "first", 70, "second")));
		}

		/**
		 * Commits an existing holder before the upsert that writes its mirrors.
		 *
		 * @param scope initial scope of the holder
		 */
		private void createMirrorHolder(@Nonnull Scope scope) {
			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(NODE, TARGET).setScope(scope).upsertVia(session);
			});
		}

		/**
		 * Writes two mirrors with distinct ranks and labels in one upsert.
		 *
		 * @param session session that writes the holder
		 * @param holder builder for the entity holding the mirrors
		 * @param secondOwner primary key of the owner of the second mirror's primary reference
		 */
		private static void upsertRankedMirrors(
			@Nonnull EvitaSessionContract session, @Nonnull EntityBuilder holder, int secondOwner
		) {
			holder
				.setOrUpdateReference(
					MIRRORS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 60).setAttribute(LABEL, "first")
				)
				.setOrUpdateReference(
					MIRRORS, secondOwner, alwaysFalse(), ref -> ref.setAttribute(RANK, 70).setAttribute(LABEL, "second")
				)
				.upsertVia(session);
		}

		/**
		 * Checks pairing and labels after commit and again after reopening the catalog.
		 *
		 * @param scope expected scope of the mirror holder and the primary owners
		 * @param labelsByOwner expected labels keyed by owner primary key, then by rank
		 */
		private void assertPairsSurviveReopen(
			@Nonnull Scope scope, @Nonnull Map<Integer, Map<Integer, String>> labelsByOwner
		) {
			final Map<Integer, Map<Integer, Integer>> beforeReopen = assertPairs(scope, labelsByOwner);
			reopen();
			assertEquals(beforeReopen, assertPairs(scope, labelsByOwner), "reference keys after reopening");
		}

		/**
		 * Checks that each rank has the same internal key and expected label at both ends.
		 *
		 * @param scope expected scope of the mirror holder and the primary owners
		 * @param labelsByOwner expected labels keyed by owner primary key, then by rank
		 * @return internal keys by owner primary key and rank
		 */
		@Nonnull
		private Map<Integer, Map<Integer, Integer>> assertPairs(
			@Nonnull Scope scope, @Nonnull Map<Integer, Map<Integer, String>> labelsByOwner
		) {
			return ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity holder = fetch(session, NODE, TARGET);
				assertEquals(scope, holder.getScope(), "mirror holder scope");
				assertEquals(2, holder.getReferences(MIRRORS).size(), "mirror count");
				final Map<Integer, Map<Integer, Integer>> keysByOwner = createHashMap(labelsByOwner.size());
				for (final Map.Entry<Integer, Map<Integer, String>> entry : labelsByOwner.entrySet()) {
					final int ownerPk = entry.getKey();
					final Map<Integer, String> labels = entry.getValue();
					final SealedEntity owner = fetch(session, NODE, ownerPk);
					final Map<Integer, Integer> keys = assertRankedPrimaryReferences(
						owner, TARGET, scope, labels.keySet()
					);
					assertEquals(keys, keysByRank(holder, MIRRORS, ownerPk), "mirror keys for owner " + ownerPk);
					assertEquals(labels, labelsByRank(owner, LINKS, TARGET), "primary labels for owner " + ownerPk);
					assertEquals(labels, labelsByRank(holder, MIRRORS, ownerPk), "mirror labels for owner " + ownerPk);
					keysByOwner.put(ownerPk, keys);
				}
				return keysByOwner;
			});
		}

		/**
		 * Reads the non-representative label of each ranked reference to a given target.
		 *
		 * @param entity entity holding the references
		 * @param name reference name
		 * @param target primary key of the referenced entity
		 * @return label by rank
		 */
		@Nonnull
		private static Map<Integer, String> labelsByRank(
			@Nonnull SealedEntity entity, @Nonnull String name, int target
		) {
			final Map<Integer, String> labels = createHashMap(2);
			for (final ReferenceContract reference : entity.getReferences(name, target)) {
				labels.put(reference.getAttribute(RANK, Integer.class), reference.getAttribute(LABEL, String.class));
			}
			return labels;
		}
	}

	/**
	 * Writes a self-reference in a later upsert of the transaction that changes the owner's scope.
	 */
	@Nested
	@DisplayName("Self-reference added after the scope change in the same transaction")
	class SeparateUpsertTest {
		/**
		 * Moves the node and adds a self-reference in separate upserts within one transaction.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors all three ranked rows when the transaction moves first and adds second")
		void shouldMirrorSelfReferenceAddedInSecondUpsertOfTransaction(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, destination);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OWNER).openForWrite().setScope(destination).upsertVia(session);
				fetch(session, NODE, OWNER).openForWrite()
					.setOrUpdateReference(LINKS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 30))
					.upsertVia(session);
			});

			assertMirrorsSurviveReopen(NODE, OWNER, destination, ALL_RANKS);
		}
	}

	/**
	 * Writes a reference to another entity in the upsert that changes the owner's scope.
	 */
	@Nested
	@DisplayName("Reference to a peer entity and scope change in one upsert")
	class PeerTargetTest {
		/**
		 * Moves the node while appending a ranked row to a peer already in the mirrors' indexed scope.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors all three ranked rows on a peer when the owner moves and adds in one upsert")
		void shouldMirrorPeerReferenceAddedWhileOwnerGainsMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(false, source, destination, destination);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OWNER).openForWrite()
					.setScope(destination)
					.setOrUpdateReference(LINKS, TARGET, alwaysFalse(), ref -> ref.setAttribute(RANK, 30))
					.upsertVia(session);
			});

			assertMirrorsSurviveReopen(PEER, TARGET, destination, ALL_RANKS);
		}
	}

	/**
	 * Moves an entity without editing its references.
	 */
	@Nested
	@DisplayName("Scope change without reference edits")
	class PlainMoveTest {
		/**
		 * Moves a node owning two ranked self-references into the only scope that indexes mirrors.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors both ranked rows on scope gain")
		void shouldMirrorSelfReferencesWhenGainingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, destination);
			moveOwner(destination);

			assertMirrorsSurviveReopen(NODE, OWNER, destination, SEEDED_RANKS);
		}

		/**
		 * Moves a node owning two ranked self-references between two scopes that index mirrors.
		 *
		 * @param source scope in which the node starts
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("Keeps both ranked rows paired when both scopes index mirrors")
		void shouldKeepSelfMirrorsWhenKeepingMirrorScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			seed(true, source, destination, Scope.values());
			moveOwner(destination);

			assertMirrorsSurviveReopen(NODE, OWNER, destination, SEEDED_RANKS);
		}

		/**
		 * Moves the holder of the only rank-50 mirror into the scope where the owner holds its ranked self-mirrors,
		 * which list the same target.
		 *
		 * @param source scope in which the owner lives and into which the other node moves
		 */
		@ParameterizedTest(name = "into {0}")
		@EnumSource(Scope.class)
		@DisplayName("Keeps every mirror when another holder of mirrors to the same target moves")
		void shouldMoveAnotherMirrorHolderOfTheSameTargetWithoutError(@Nonnull Scope source) {
			seed(true, source, other(source), Scope.values());
			final Map<Integer, Integer> seededPair = ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					return assertOtherPair(session, NODE);
				}
			);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OTHER).openForWrite().setScope(source).upsertVia(session);
			});

			final Map<Integer, Integer> selfPairs = assertOtherHolderMoved(source, seededPair);
			reopen();
			assertEquals(selfPairs, assertOtherHolderMoved(source, seededPair), "reference keys after reopening");
		}
	}

	/**
	 * Creates an entity together with its self-references.
	 */
	@Nested
	@DisplayName("Self-reference set on entity creation")
	class NewEntityTest {
		/**
		 * Creates a node with its first self-reference in a scope that indexes the mirror.
		 *
		 * @param scope scope in which the node is created
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors a non-duplicate self-reference set on creation")
		void shouldMirrorSelfReferenceOfNewlyCreatedEntity(@Nonnull Scope scope) {
			defineSchema(NODE, false, scope);
			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.makeCatalogAlive(TEST_CATALOG);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(NODE, OWNER).setScope(scope).setReference(LINKS, OWNER).upsertVia(session);
			});

			assertSingleSelfMirrorSurvivesReopen(scope);
		}

		/**
		 * Creates a node with two ranked self-references in a scope that indexes their mirrors.
		 *
		 * @param scope scope in which the node is created
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("Mirrors two ranked self-references set on creation")
		void shouldMirrorRankedSelfReferencesOfNewlyCreatedEntity(@Nonnull Scope scope) {
			defineSchema(NODE, true, scope);
			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.makeCatalogAlive(TEST_CATALOG);

			ReflectedSelfReferenceAddedOnScopeGainTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(NODE, OWNER)
					.setScope(scope)
					.setOrUpdateReference(LINKS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 10))
					.setOrUpdateReference(LINKS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 20))
					.upsertVia(session);
			});

			final Map<Integer, Integer> selfPairs = assertSelfPairs(scope, SEEDED_RANKS);
			reopen();
			assertEquals(selfPairs, assertSelfPairs(scope, SEEDED_RANKS), "reference keys after reopening");
		}
	}

	/**
	 * Defines the ranked schema, seeds two ranked rows (10, 20) to the same target and one row (50) to another
	 * entity, makes the catalog alive, and checks the seeded rows and any self-mirrors they already have.
	 *
	 * @param self whether the owner is its own target
	 * @param source initial owner scope
	 * @param destination scope in which the other entities live
	 * @param mirrorScopes scopes in which mirrors are indexed
	 */
	private void seed(boolean self, @Nonnull Scope source, @Nonnull Scope destination, @Nonnull Scope... mirrorScopes) {
		final String targetType = self ? NODE : PEER;
		final int target = self ? OWNER : TARGET;
		defineSchema(targetType, true, mirrorScopes);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(NODE, OWNER).setScope(source).upsertVia(session);
			if (!self) {
				session.createNewEntity(targetType, TARGET).setScope(destination).upsertVia(session);
			}
			session.createNewEntity(targetType, OTHER).setScope(destination).upsertVia(session);
			final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
			owner.setOrUpdateReference(LINKS, target, alwaysFalse(), ref -> ref.setAttribute(RANK, 10));
			owner.setOrUpdateReference(LINKS, target, alwaysFalse(), ref -> ref.setAttribute(RANK, 20));
			owner.setOrUpdateReference(LINKS, OTHER, alwaysFalse(), ref -> ref.setAttribute(RANK, 50));
			owner.upsertVia(session);
		});
		this.evita.makeCatalogAlive(TEST_CATALOG);
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			final Map<Integer, Integer> primary = keysByRank(owner, LINKS, target);
			assertEquals(SEEDED_RANKS, primary.keySet());
			if (self) {
				final Map<Integer, Integer> expected = Set.of(mirrorScopes).contains(source) ? primary : Map.of();
				assertEquals(expected, keysByRank(owner, MIRRORS, OWNER), "self-mirrors before the move");
			}
		});
	}

	/**
	 * Defines nodes whose `links` reference is mirrored by `mirrors` on the target type.
	 *
	 * @param targetType type of the referenced entity, which holds the mirrors
	 * @param ranked whether rows to one target may repeat, told apart by their representative rank
	 * @param mirrorScopes scopes in which mirrors are indexed
	 */
	private void defineSchema(@Nonnull String targetType, boolean ranked, @Nonnull Scope... mirrorScopes) {
		final Cardinality cardinality = ranked ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE;
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(targetType).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(NODE)
				.withoutGeneratedPrimaryKey()
				.withReferenceToEntity(
					LINKS, targetType, cardinality,
					ref -> {
						ref.indexedForFilteringInScope(Scope.values());
						if (ranked) {
							ref.withAttribute(RANK, Integer.class, attr -> attr.filterable().representative())
								.withAttribute(LABEL, String.class, attr -> attr.nullable());
						}
					}
				)
				.updateVia(session);
			session.defineEntitySchema(targetType)
				.withReflectedReferenceToEntity(
					MIRRORS, NODE, LINKS,
					ref -> ref.withCardinality(cardinality)
						.withAttributesInherited()
						.indexedForFilteringInScope(mirrorScopes)
				)
				.updateVia(session);
		});
	}

	/**
	 * Moves the owner to another scope without touching its references.
	 *
	 * @param destination scope the owner moves to
	 */
	private void moveOwner(@Nonnull Scope destination) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			fetch(session, NODE, OWNER).openForWrite().setScope(destination).upsertVia(session);
		});
	}

	/**
	 * Moves the owner and inserts a third ranked self-reference in the same builder upsert.
	 *
	 * @param destination scope the owner moves to
	 */
	private void moveAndAddRankedSelfReference(@Nonnull Scope destination) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			fetch(session, NODE, OWNER).openForWrite()
				.setScope(destination)
				.setOrUpdateReference(LINKS, OWNER, alwaysFalse(), ref -> ref.setAttribute(RANK, 30))
				.upsertVia(session);
		});
	}

	/**
	 * Seeds a node without references, moves it and inserts its first self-reference, then checks the mirror.
	 *
	 * @param source scope in which the node starts
	 * @param mirrorScopes scopes in which mirrors are indexed
	 */
	private void assertSingleSelfMirrorAfterMove(@Nonnull Scope source, @Nonnull Scope... mirrorScopes) {
		final Scope destination = other(source);
		defineSchema(NODE, false, mirrorScopes);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(NODE, OWNER).setScope(source).upsertVia(session);
		});
		this.evita.makeCatalogAlive(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			fetch(session, NODE, OWNER).openForWrite()
				.setScope(destination)
				.setReference(LINKS, OWNER)
				.upsertVia(session);
		});
		assertSingleSelfMirrorSurvivesReopen(destination);
	}

	/**
	 * Closes the engine and starts a new one over the same data folders.
	 */
	private void reopen() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Verifies the owner's single self-reference pair immediately and after reopening the same catalog.
	 *
	 * @param scope expected owner scope
	 */
	private void assertSingleSelfMirrorSurvivesReopen(@Nonnull Scope scope) {
		final int beforeReopen = assertSingleSelfMirror(scope);
		reopen();
		assertEquals(beforeReopen, assertSingleSelfMirror(scope), "mirror key after reopening");
	}

	/**
	 * Checks that the owner holds exactly one self-reference and one self-mirror sharing its internal key.
	 *
	 * @param scope expected owner scope
	 * @return the internal key shared by both ends
	 */
	private int assertSingleSelfMirror(@Nonnull Scope scope) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			assertEquals(scope, owner.getScope(), "owner scope");
			assertEquals(1, owner.getReferences(LINKS).size(), "primary reference count");
			assertEquals(1, owner.getReferences(MIRRORS).size(), "mirror count");
			final int primaryKey = owner.getReference(LINKS, OWNER).orElseThrow()
				.getReferenceKey().internalPrimaryKey();
			assertEquals(
				primaryKey,
				owner.getReference(MIRRORS, OWNER).orElseThrow().getReferenceKey().internalPrimaryKey(),
				"mirror key"
			);
			return primaryKey;
		});
	}

	/**
	 * Checks the owner's scope and that each of its ranked self-references is paired with a self-mirror.
	 *
	 * @param scope expected owner scope
	 * @param ranks expected ranks of the self-references
	 * @return the self-reference key for each rank
	 */
	@Nonnull
	private Map<Integer, Integer> assertSelfPairs(@Nonnull Scope scope, @Nonnull Set<Integer> ranks) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			final Map<Integer, Integer> primary = assertRankedPrimaryReferences(owner, OWNER, scope, ranks);
			assertEquals(primary, keysByRank(owner, MIRRORS, OWNER), "self-mirror keys by rank");
			return primary;
		});
	}

	/**
	 * Checks that the other node moved and that every pair the owner takes part in kept its keys.
	 *
	 * @param scope scope the other node moved to, which is the owner's scope as well
	 * @param seededPair key of the owner's row to the other node before the move
	 * @return the self-reference key for each rank
	 */
	@Nonnull
	private Map<Integer, Integer> assertOtherHolderMoved(
		@Nonnull Scope scope, @Nonnull Map<Integer, Integer> seededPair
	) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertEquals(scope, fetch(session, NODE, OTHER).getScope(), "other node scope");
			assertEquals(seededPair, keysByRank(fetch(session, NODE, OWNER), LINKS, OTHER), "row to the other node");
		});
		return assertMirrors(NODE, OWNER, scope, SEEDED_RANKS);
	}

	/**
	 * Checks that the other node's two mirrors to the owner are paired with the owner's rows to it, and that the
	 * owner's ranked self-references kept their pairs.
	 *
	 * @param scope scope in which both nodes live
	 * @return the key of each of the owner's rows to the other node by rank
	 */
	@Nonnull
	private Map<Integer, Integer> assertMirrorWrittenByOther(@Nonnull Scope scope) {
		final Map<Integer, Integer> toOther = this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			final SealedEntity mirrorOwner = fetch(session, NODE, OTHER);
			final Map<Integer, Integer> primary = assertRankedPrimaryReferences(owner, OTHER, scope, Set.of(50, 60));
			assertEquals(scope, mirrorOwner.getScope(), "mirror owner scope");
			assertEquals(primary, keysByRank(mirrorOwner, MIRRORS, OWNER), "other node's mirror keys");
			return primary;
		});
		assertSelfPairs(scope, SEEDED_RANKS);
		return toOther;
	}

	/**
	 * Verifies that both ends agree immediately after the upsert and after reopening the same catalog.
	 *
	 * @param targetType type of the entity holding the mirrors
	 * @param target primary key of the entity holding the mirrors
	 * @param destination scope the owner moves to
	 * @param ranks expected ranks of the owner's rows to the target
	 */
	private void assertMirrorsSurviveReopen(
		@Nonnull String targetType, int target, @Nonnull Scope destination, @Nonnull Set<Integer> ranks
	) {
		final Map<Integer, Integer> beforeReopen = assertMirrors(targetType, target, destination, ranks);
		reopen();
		assertEquals(
			beforeReopen, assertMirrors(targetType, target, destination, ranks), "reference keys after reopening"
		);
	}

	/**
	 * Checks the destination scope, ranks, and one-to-one pairing of primary references and mirrors, including the
	 * owner's row to the other entity.
	 *
	 * @param targetType type of the entity holding the mirrors
	 * @param target primary key of the entity holding the mirrors
	 * @param destination expected owner scope
	 * @param ranks expected ranks of the owner's rows to the target
	 * @return the primary reference key for each rank
	 */
	@Nonnull
	private Map<Integer, Integer> assertMirrors(
		@Nonnull String targetType, int target, @Nonnull Scope destination, @Nonnull Set<Integer> ranks
	) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			final Map<Integer, Integer> primary = assertRankedPrimaryReferences(owner, target, destination, ranks);
			final SealedEntity mirrorOwner = fetch(session, targetType, target);
			assertEquals(primary, keysByRank(mirrorOwner, MIRRORS, OWNER), "mirror keys by rank");
			assertOtherPair(session, targetType);
			return primary;
		});
	}

	/**
	 * Verifies that the owner keeps its ranked self-references without mirrors, immediately after the upsert and
	 * after reopening the same catalog.
	 *
	 * @param destination expected owner scope
	 * @param ranks expected ranks of the self-references
	 */
	private void assertMirrorsDroppedSurviveReopen(@Nonnull Scope destination, @Nonnull Set<Integer> ranks) {
		final Map<Integer, Integer> beforeReopen = assertMirrorsDropped(destination, ranks);
		reopen();
		assertEquals(beforeReopen, assertMirrorsDropped(destination, ranks), "reference keys after reopening");
	}

	/**
	 * Checks the owner's ranked self-references and that neither the owner nor the other node holds a mirror.
	 *
	 * @param destination expected owner scope
	 * @param ranks expected ranks of the self-references
	 * @return the self-reference key for each rank
	 */
	@Nonnull
	private Map<Integer, Integer> assertMirrorsDropped(@Nonnull Scope destination, @Nonnull Set<Integer> ranks) {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity owner = fetch(session, NODE, OWNER);
			final Map<Integer, Integer> primary = assertRankedPrimaryReferences(owner, OWNER, destination, ranks);
			assertTrue(owner.getReferences(MIRRORS).isEmpty(), "no mirrors in the destination scope");
			assertTrue(fetch(session, NODE, OTHER).getReferences(MIRRORS).isEmpty(), "no mirror on the other node");
			return primary;
		});
	}

	/**
	 * Checks that the owner's rank-50 row to the other entity is paired with that entity's mirror.
	 *
	 * @param session session to read with
	 * @param otherType type of the other entity
	 * @return the key of the row to the other entity by rank
	 */
	@Nonnull
	private static Map<Integer, Integer> assertOtherPair(
		@Nonnull EvitaSessionContract session, @Nonnull String otherType
	) {
		final Map<Integer, Integer> primary = keysByRank(fetch(session, NODE, OWNER), LINKS, OTHER);
		assertEquals(Set.of(50), primary.keySet(), "rank of the row to the other entity");
		assertEquals(
			primary, keysByRank(fetch(session, otherType, OTHER), MIRRORS, OWNER), "other entity's mirror keys"
		);
		return primary;
	}

	/**
	 * Checks the scope, ranks, and distinct keys of the owner's rows to one target.
	 *
	 * @param owner entity holding the primary references
	 * @param target primary key of the referenced entity
	 * @param scope expected owner scope
	 * @param ranks expected ranks of the rows
	 * @return the primary reference key for each rank
	 */
	@Nonnull
	private static Map<Integer, Integer> assertRankedPrimaryReferences(
		@Nonnull SealedEntity owner, int target, @Nonnull Scope scope, @Nonnull Set<Integer> ranks
	) {
		final Map<Integer, Integer> primary = keysByRank(owner, LINKS, target);
		assertEquals(scope, owner.getScope(), "owner scope");
		assertEquals(ranks, primary.keySet(), "primary reference ranks");
		assertEquals(ranks.size(), Set.copyOf(primary.values()).size(), "distinct primary reference keys");
		return primary;
	}

	/**
	 * Reads the internal primary keys of references from an entity to a given target.
	 *
	 * @param entity entity holding the references
	 * @param name reference name
	 * @param target primary key of the referenced entity
	 * @return internal primary key by rank
	 */
	@Nonnull
	private static Map<Integer, Integer> keysByRank(@Nonnull SealedEntity entity, @Nonnull String name, int target) {
		return entity.getReferences(name, target).stream()
			.collect(toMap(
				ref -> ref.getAttribute(RANK, Integer.class),
				ref -> ref.getReferenceKey().internalPrimaryKey()
			));
	}

	/**
	 * Reads the label of the entity's reference to the owner with the given rank.
	 *
	 * @param entity entity holding the references
	 * @param name reference name
	 * @param rank rank of the reference
	 * @return the label, or `null` when the reference has none
	 */
	@Nullable
	private static String labelOf(@Nonnull SealedEntity entity, @Nonnull String name, int rank) {
		final ReferenceContract reference = entity.getReferences(name, OWNER).stream()
			.filter(ref -> Integer.valueOf(rank).equals(ref.getAttribute(RANK, Integer.class)))
			.findFirst()
			.orElseThrow();
		return reference.getAttribute(LABEL, String.class);
	}

	/**
	 * Fetches an entity with all its references and their attributes in either scope.
	 *
	 * @param session session to read with
	 * @param type entity type
	 * @param pk entity primary key
	 * @return the entity
	 */
	@Nonnull
	private static SealedEntity fetch(@Nonnull EvitaSessionContract session, @Nonnull String type, int pk) {
		return session.getEntity(type, pk, Scope.values(), referenceContentAllWithAttributes()).orElseThrow();
	}

	/**
	 * Returns the scope on the other side of the move.
	 *
	 * @param scope current scope
	 * @return the other scope
	 */
	@Nonnull
	private static Scope other(@Nonnull Scope scope) {
		return scope == Scope.LIVE ? Scope.ARCHIVED : Scope.LIVE;
	}
}
