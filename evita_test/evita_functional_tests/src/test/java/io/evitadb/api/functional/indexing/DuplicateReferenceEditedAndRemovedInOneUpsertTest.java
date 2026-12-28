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
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeEquals;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.api.query.QueryConstraints.referenceHaving;
import static io.evitadb.api.query.QueryConstraints.scope;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies storage, reflection and filtering for duplicate references whose representative rank one upsert edits and
 * which the same upsert then removes, with and without a scope move, for a self reference, for a new reference taking
 * the rank left behind, and with controls for the edit or the removal alone.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Duplicate references edited and removed in one upsert")
@Tag(INDEXING)
@Tag(REFERENCE)
class DuplicateReferenceEditedAndRemovedInOneUpsertTest implements EvitaTestSupport {
	private static final String SCOPES_AND_REFLECTIONS =
		"io.evitadb.api.functional.indexing.DuplicateReferenceEditedAndRemovedInOneUpsertTest#scopesAndReflections";
	private static final String NODE = "Node";
	private static final String PEER = "Peer";
	private static final String LINKS = "links";
	private static final String MIRRORS = "mirrors";
	private static final String RANK = "rank";
	private static final int OWNER = 1;
	private static final int TARGET = 2;
	private static final int OTHER = 3;
	private static final int FIRST_RANK = 10;
	private static final int SECOND_RANK = 20;
	private static final int EDITED_RANK = 30;
	private static final int OTHER_RANK = 50;

	private TestPaths paths;
	private Evita evita;
	/**
	 * Collection of the entity the owner's duplicate references point to, set by the seed method.
	 */
	private String targetType;
	/**
	 * Primary key of the entity the owner's duplicate references point to, set by the seed method.
	 */
	private int targetPrimaryKey;
	/**
	 * Stored key of the reflected fixture's reference to the other target, `null` in fixtures without it.
	 */
	@Nullable
	private ReferenceKey otherLink;

	/**
	 * Starts evitaDB in fresh test folders and defines an empty catalog.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("DuplicateReferenceEditedAndRemovedInOneUpsert");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Closes evitaDB and removes its test folders.
	 */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Maps the owner to an editor that propagates each reference configuration to the entity builder.
	 */
	@EntityRef(NODE)
	public interface OwnerEditor extends InstanceEditor<OwnerEditor> {

		/**
		 * Updates the existing link to the given target.
		 *
		 * @param target the referenced entity primary key
		 * @param configure callback for the rank editor
		 */
		@ReferenceRef(LINKS)
		void updateLink(int target, @Nonnull Consumer<LinkEditor> configure);

		/**
		 * Updates the same row through a separate reference proxy.
		 *
		 * @param target the referenced entity primary key
		 * @param configure callback for the alternate editor
		 */
		@ReferenceRef(LINKS)
		void updateOtherLink(int target, @Nonnull Consumer<OtherLinkEditor> configure);
	}

	/**
	 * Edits the rank attribute on a link.
	 */
	public interface LinkEditor {

		/**
		 * Assigns the rank used for this link.
		 *
		 * @param rank the new rank
		 */
		@AttributeRef(RANK)
		void setRank(int rank);

		/**
		 * Assigns the note on this link.
		 *
		 * @param note the new note
		 */
		@AttributeRef("note")
		void setNote(@Nonnull String note);
	}

	/** Alternate projection of a link used to obtain a separate editor for the rank. */
	public interface OtherLinkEditor {

		/**
		 * Assigns the rank on the link.
		 *
		 * @param rank the new rank
		 */
		@AttributeRef(RANK)
		void setRank(int rank);
	}

	/**
	 * Stores the original attribute value after two updates in one edit through both public editors.
	 */
	@Nested
	@DisplayName("when an upsert restores a reference attribute")
	class AttributeRoundTrip {

		/** Checks the persisted rank separately after using the entity builder and the proxy. */
		@Test
		@DisplayName("stores the original rank after two updates through the builder or proxy")
		void shouldStoreOriginalRankWhenUpdatedAndRestoredInOneEdit() {
			final Evita database = DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita;
			database.updateCatalog(TEST_CATALOG, session -> {
				seedUniqueLinks(session);
			});
			database.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
				owner.updateReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, EDITED_RANK));
				owner.updateReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, FIRST_RANK));
				owner.upsertVia(session);
			});
			database.updateCatalog(TEST_CATALOG, session -> {
				final OwnerEditor owner = session.getEntity(
					OwnerEditor.class, OWNER, referenceContentAllWithAttributes()
				).orElseThrow();
				owner.updateLink(OTHER, ref -> ref.setRank(EDITED_RANK));
				owner.updateLink(OTHER, ref -> ref.setRank(FIRST_RANK));
				owner.upsertVia(session);
			});
			database.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = fetch(session, NODE, OWNER);
				assertAll(
					() -> assertEquals(FIRST_RANK, owner.getReference(LINKS, TARGET).orElseThrow()
						.getAttribute(RANK, Integer.class), "builder"),
					() -> assertEquals(FIRST_RANK, owner.getReference(LINKS, OTHER).orElseThrow()
						.getAttribute(RANK, Integer.class), "proxy")
				);
				return null;
			});
		}

		/** Replaces the stored content of a link twice in one edit, and the second call repeats a part of the first. */
		@Test
		@DisplayName("Stores the content of the second replacement when a link is replaced twice")
		void shouldStoreSecondReplacementWhenLinkIsReplacedTwice() {
			DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedUniqueLinks(session);
				fetch(session, NODE, OWNER).openForWrite()
					.updateReference(LINKS, TARGET, ref -> ref.setAttribute("note", "stored"))
					.upsertVia(session);

				final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
				owner.setReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, EDITED_RANK));
				owner.setReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, EDITED_RANK));
				owner.setReference(
					LINKS, OTHER, ref -> ref.setAttribute(RANK, EDITED_RANK).setAttribute("note", "added")
				);
				owner.setReference(LINKS, OTHER, ref -> ref.setAttribute(RANK, FIRST_RANK));
				owner.upsertVia(session);

				final SealedEntity stored = fetch(session, NODE, OWNER);
				final ReferenceContract repeated = stored.getReference(LINKS, TARGET).orElseThrow();
				final ReferenceContract restored = stored.getReference(LINKS, OTHER).orElseThrow();
				assertAll(
					() -> assertEquals(EDITED_RANK, repeated.getAttribute(RANK, Integer.class), "repeated value"),
					() -> assertNull(repeated.getAttribute("note", String.class), "attribute left out twice"),
					() -> assertTrue(repeated.getGroup().isEmpty(), "group left out twice"),
					() -> assertEquals(FIRST_RANK, restored.getAttribute(RANK, Integer.class), "stored value"),
					() -> assertNull(restored.getAttribute("note", String.class), "attribute added and left out")
				);
			});
		}

		/**
		 * A held proxy that changes another attribute must preserve a later rank edit.
		 *
		 * @param heldRank the rank written by the held proxy first, the stored one or another one
		 */
		@ParameterizedTest
		@ValueSource(ints = {FIRST_RANK, SECOND_RANK})
		@DisplayName("Keeps a newer rank when a held proxy updates the note")
		void shouldKeepLaterRankWhenHeldProxyUpdatesNote(int heldRank) {
			final Evita database = DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita;
			database.updateCatalog(TEST_CATALOG, session -> {
				seedUniqueLinks(session);
				final OwnerEditor owner = session.getEntity(
					OwnerEditor.class, OWNER, referenceContentAllWithAttributes()
				).orElseThrow();
				final AtomicReference<LinkEditor> held = new AtomicReference<>();
				owner.updateLink(TARGET, link -> {
					held.set(link);
					link.setRank(heldRank);
				});
				owner.toMutation();
				owner.updateOtherLink(TARGET, link -> link.setRank(EDITED_RANK));
				held.get().setNote("updated");
				owner.upsertVia(session);

				final ReferenceContract link = fetch(session, NODE, OWNER).getReference(LINKS, TARGET).orElseThrow();
				assertEquals(EDITED_RANK, link.getAttribute(RANK, Integer.class));
				assertEquals("updated", link.getAttribute("note", String.class));
			});
		}

		/** A business-key mutation and a subsequent update must both reach storage. */
		@Test
		@DisplayName("Updates a row after queuing a raw attribute mutation keyed by target")
		void shouldKeepRawAttributeMutationWhenUpdatingSameRow() {
			DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedUniqueLinks(session);
				final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
				owner.mutateReference(new ReferenceAttributeMutation(
					new ReferenceKey(LINKS, TARGET), new UpsertAttributeMutation(RANK, EDITED_RANK)
				));
				owner.updateReference(LINKS, TARGET, ref -> ref.setAttribute("note", "updated"));
				owner.upsertVia(session);

				final ReferenceContract link = fetch(session, NODE, OWNER).getReference(LINKS, TARGET).orElseThrow();
				assertEquals(EDITED_RANK, link.getAttribute(RANK, Integer.class));
				assertEquals("updated", link.getAttribute("note", String.class));
			});
		}

		/** A group edit requires only the reference itself to be fetched. */
		@Test
		@DisplayName("Updates a group when reference attributes were not fetched")
		void shouldUpdateGroupWhenReferenceAttributesWereNotFetched() {
			DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				seedUniqueLinks(session);
				final EntityBuilder owner = session.getEntity(NODE, OWNER, referenceContent(LINKS))
					.orElseThrow().openForWrite();
				owner.updateReference(LINKS, TARGET, ref -> ref.setGroup(20));
				owner.upsertVia(session);

				final ReferenceContract link = fetch(session, NODE, OWNER).getReference(LINKS, TARGET).orElseThrow();
				assertEquals(20, link.getGroup().orElseThrow().getPrimaryKey());
				assertEquals(FIRST_RANK, link.getAttribute(RANK, Integer.class));
			});
		}

		/**
		 * Stores two unique links, with a group on the first link.
		 *
		 * @param session session that owns the test catalog
		 */
		private void seedUniqueLinks(@Nonnull EvitaSessionContract session) {
			session.defineEntitySchema(NODE).withoutGeneratedPrimaryKey()
				.withReferenceTo(LINKS, PEER, Cardinality.ZERO_OR_MORE, ref -> ref
					.withGroupType("group")
					.withAttribute(RANK, Integer.class)
					.withAttribute("note", String.class, attr -> attr.nullable()))
				.updateVia(session);
			session.createNewEntity(NODE, OWNER)
				.setReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, FIRST_RANK).setGroup(10))
				.setReference(LINKS, OTHER, ref -> ref.setAttribute(RANK, FIRST_RANK))
				.upsertVia(session);
		}
	}

	/**
	 * Pending reference changes made through an entity builder.
	 */
	@Nested
	@DisplayName("when an upsert includes a pending reference removal")
	class PendingReferenceRemoval {

		/**
		 * A refused removal leaves the pending reference available to store.
		 */
		@Test
		@DisplayName("stores the pending reference after refusing removal by target")
		void shouldKeepPendingInsertWhenRemovalByTargetIsRefused() {
			createOwner(Cardinality.ZERO_OR_MORE_WITH_DUPLICATES);
			final Evita database = DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita;
			final List<Integer> pendingRanks = database.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
				owner.setOrUpdateReference(LINKS, TARGET, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK));
				assertThrows(ReferenceAllowsDuplicatesException.class, () -> owner.removeReference(LINKS, TARGET));
				final List<Integer> ranks = owner.getReferences(LINKS).stream()
					.map(ref -> ref.getAttribute(RANK, Integer.class))
					.toList();
				owner.upsertVia(session);
				return ranks;
			});
			final List<Integer> storedRanks = database.queryCatalog(TEST_CATALOG, session -> {
				return fetch(session, NODE, OWNER).getReferences(LINKS, TARGET).stream()
					.map(ref -> ref.getAttribute(RANK, Integer.class))
					.toList();
			});
			assertAll(
				() -> assertEquals(List.of(FIRST_RANK), pendingRanks),
				() -> assertEquals(List.of(FIRST_RANK), storedRanks)
			);
		}

		/**
		 * A canceled draft leaves the persisted owner untouched.
		 */
		@Test
		@DisplayName("stores no reference when a draft is inserted and removed")
		void shouldStoreNoReferenceWhenDraftRowIsInsertedAndRemoved() {
			createOwner(Cardinality.ZERO_OR_MORE);
			final Evita database = DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita;
			final boolean emptyMutation = database.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
				final ReferenceKey key = new ReferenceKey(LINKS, TARGET, -1);
				owner.mutateReference(new InsertReferenceMutation(key));
				owner.mutateReference(new RemoveReferenceMutation(key));
				final boolean empty = owner.toMutation().isEmpty();
				owner.upsertVia(session);
				return empty;
			});
			assertTrue(emptyMutation);
			database.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(fetch(session, NODE, OWNER).getReferences(LINKS).isEmpty());
				return null;
			});
		}

		/**
		 * A projection without references still needs to emit mutations that can target a stored row.
		 *
		 * @param knownKey whether to include the stored internal primary key
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Emits the insert, rank change and removal for an unfetched reference")
		void shouldKeepAllMutationsWhenStoredReferenceWasNotFetched(boolean knownKey) {
			createOwner(Cardinality.ZERO_OR_MORE);
			final Evita database = DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita;
			database.updateCatalog(TEST_CATALOG, session -> {
				fetch(session, NODE, OWNER).openForWrite()
					.setReference(LINKS, TARGET, ref -> ref.setAttribute(RANK, FIRST_RANK))
					.upsertVia(session);
			});
			database.queryCatalog(TEST_CATALOG, session -> {
				final ReferenceKey storedKey = fetch(session, NODE, OWNER)
					.getReference(LINKS, TARGET).orElseThrow().getReferenceKey();
				assertTrue(storedKey.internalPrimaryKey() > 0);
				final SealedEntity projection = session.getEntity(NODE, OWNER, Scope.values()).orElseThrow();
				assertFalse(projection.referencesAvailable());
				final EntityBuilder owner = projection.openForWrite();
				final ReferenceKey key = knownKey ? storedKey : new ReferenceKey(LINKS, TARGET);
				final ReferenceAttributeMutation rankChange = editRank(key, EDITED_RANK);
				final RemoveReferenceMutation removal = new RemoveReferenceMutation(key);
				owner.mutateReference(new InsertReferenceMutation(key));
				owner.mutateReference(rankChange);
				owner.mutateReference(removal);

				final EntityUpsertMutation upsert = assertInstanceOf(
					EntityUpsertMutation.class, owner.toMutation().orElse(null)
				);
				final List<? extends LocalMutation<?, ?>> changes = upsert.getLocalMutations();
				assertEquals(3, changes.size());
				assertTrue(changes.stream().anyMatch(InsertReferenceMutation.class::isInstance));
				assertTrue(changes.contains(rankChange));
				assertTrue(changes.contains(removal));
				for (final LocalMutation<?, ?> change : changes) {
					final ReferenceMutation<?> referenceChange = assertInstanceOf(ReferenceMutation.class, change);
					assertEquals(key.internalPrimaryKey(), referenceChange.getReferenceKey().internalPrimaryKey());
				}
				return null;
			});
		}

		/**
		 * Creates the owner with an empty reference set.
		 *
		 * @param cardinality the cardinality of its reference to the peer
		 */
		private void createOwner(@Nonnull Cardinality cardinality) {
			DuplicateReferenceEditedAndRemovedInOneUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(NODE).withoutGeneratedPrimaryKey()
					.withReferenceTo(LINKS, PEER, cardinality,
						ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.representative()))
					.updateVia(session);
				session.createNewEntity(NODE, OWNER).upsertVia(session);
			});
		}
	}

	/**
	 * One upsert edits the representative rank of one duplicate and removes the same duplicate.
	 */
	@Nested
	@DisplayName("when one upsert edits a reference and removes it")
	class EditAndRemoval {

		/**
		 * An edit to a free rank followed by a removal leaves only the sibling and its mirror.
		 *
		 * @param scope the scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "in {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("keeps only the sibling after an edit to a free rank and a removal")
		void shouldKeepOnlySiblingWhenReferenceIsEditedToFreeRankAndRemoved(@Nonnull Scope scope, boolean reflected) {
			final Map<Integer, ReferenceKey> keys = seed(scope, reflected);

			upsert(editRank(keys.get(FIRST_RANK), EDITED_RANK), new RemoveReferenceMutation(keys.get(FIRST_RANK)));

			assertSurvivor(scope, keys.get(SECOND_RANK));
		}

		/**
		 * A removed reference briefly takes its sibling's rank while the owner stays in its scope.
		 *
		 * @param scope the scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "in {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("finds the survivor when its removed sibling briefly took its rank, also after a restart")
		void shouldFindSurvivorByRankWhenRemovedSiblingBrieflyTookIt(@Nonnull Scope scope, boolean reflected) {
			final Map<Integer, ReferenceKey> keys = seed(scope, reflected);

			upsert(editRank(keys.get(FIRST_RANK), SECOND_RANK), new RemoveReferenceMutation(keys.get(FIRST_RANK)));

			assertSurvivor(scope, keys.get(SECOND_RANK));
			reopen();
			assertSurvivor(scope, keys.get(SECOND_RANK));
		}

		/**
		 * Removing the sibling between the edit and the removal must not leave the edited reference without a
		 * partition.
		 *
		 * @param scope the scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "in {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("removes both references when the sibling is removed between a colliding edit and the removal")
		void shouldRemoveBothWhenSiblingIsRemovedBetweenCollidingEditAndRemoval(
			@Nonnull Scope scope,
			boolean reflected
		) {
			final Map<Integer, ReferenceKey> keys = seed(scope, reflected);

			upsert(
				editRank(keys.get(FIRST_RANK), SECOND_RANK),
				new RemoveReferenceMutation(keys.get(SECOND_RANK)),
				new RemoveReferenceMutation(keys.get(FIRST_RANK))
			);

			assertState(scope, Map.of(), FIRST_RANK, SECOND_RANK, EDITED_RANK);
		}

		/**
		 * A sibling edited into the original rank of a reference that is edited away and removed keeps that rank.
		 *
		 * @param scope the scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "in {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("keeps the sibling that takes the original rank of a reference edited away and removed")
		void shouldKeepSiblingWhenItTakesOriginalRankOfReferenceEditedAwayAndRemoved(
			@Nonnull Scope scope,
			boolean reflected
		) {
			final Map<Integer, ReferenceKey> keys = seed(scope, reflected);
			final ReferenceKey sibling = keys.get(SECOND_RANK);

			upsert(
				editRank(keys.get(FIRST_RANK), EDITED_RANK),
				editRank(sibling, FIRST_RANK),
				new RemoveReferenceMutation(keys.get(FIRST_RANK))
			);

			assertState(scope, Map.of(FIRST_RANK, sibling.internalPrimaryKey()), SECOND_RANK, EDITED_RANK);
		}
	}

	/**
	 * The same upsert also moves the owner to the other scope.
	 */
	@Nested
	@DisplayName("when the same upsert also moves the owner to another scope")
	class WithScopeMove {

		/**
		 * A removed reference briefly takes its sibling's rank after a scope move in the same upsert.
		 *
		 * @param source the starting scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "from {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("finds the survivor in the destination scope after a move, also after a restart")
		void shouldFindSurvivorByRankWhenRemovedSiblingBrieflyTookItWhileMoving(
			@Nonnull Scope source,
			boolean reflected
		) {
			final Map<Integer, ReferenceKey> keys = seed(source, reflected);
			final Scope destination = otherScope(source);

			upsert(
				new SetEntityScopeMutation(destination),
				editRank(keys.get(FIRST_RANK), SECOND_RANK),
				new RemoveReferenceMutation(keys.get(FIRST_RANK))
			);

			assertSurvivor(destination, keys.get(SECOND_RANK));
			reopen();
			assertSurvivor(destination, keys.get(SECOND_RANK));
		}

		/**
		 * The scope move reads the reference after its rank changes and before its removal.
		 *
		 * @param source the starting scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "from {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("keeps the survivor when the scope move follows a non-colliding edit")
		void shouldKeepSurvivorWhenScopeMovesBetweenNonCollidingEditAndRemoval(
			@Nonnull Scope source,
			boolean reflected
		) {
			final Map<Integer, ReferenceKey> keys = seed(source, reflected);
			final Scope destination = otherScope(source);

			upsert(
				editRank(keys.get(FIRST_RANK), EDITED_RANK),
				new SetEntityScopeMutation(destination),
				new RemoveReferenceMutation(keys.get(FIRST_RANK))
			);

			assertSurvivor(destination, keys.get(SECOND_RANK));
		}
	}

	/**
	 * A reference inserted by the upsert takes a rank that another duplicate leaves in the same upsert.
	 */
	@Nested
	@DisplayName("when a new reference takes the rank another one leaves")
	class InsertionAtVacatedRank {

		/**
		 * A new duplicate inserted at the rank a removed reference held before its edit gets its own mirror.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("mirrors a replacement inserted at the original rank of a reference edited and removed")
		void shouldMirrorReplacementReinsertedAtOriginalRankAfterEditAndRemoval(@Nonnull Scope scope) {
			final Map<Integer, ReferenceKey> keys = seed(scope, true);
			final ReferenceKey edited = keys.get(FIRST_RANK);
			final ReferenceKey replacement = new ReferenceKey(LINKS, TARGET, -1);

			upsert(
				editRank(edited, EDITED_RANK),
				new RemoveReferenceMutation(edited),
				new InsertReferenceMutation(replacement),
				editRank(replacement, FIRST_RANK)
			);

			final ReferenceKey inserted = keysByRank().get(FIRST_RANK);
			assertNotNull(inserted, "a reference holds the original rank");
			assertNotEquals(edited.internalPrimaryKey(), inserted.internalPrimaryKey(), "the replacement is a new row");
			assertState(
				scope,
				Map.of(
					FIRST_RANK, inserted.internalPrimaryKey(),
					SECOND_RANK, keys.get(SECOND_RANK).internalPrimaryKey()
				),
				EDITED_RANK
			);
		}

		/**
		 * A new duplicate inserted at the rank a surviving reference is edited away from gets its own mirror.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("mirrors a reference inserted at the rank a surviving sibling is edited away from")
		void shouldMirrorReferenceInsertedAtRankSiblingIsEditedAwayFrom(@Nonnull Scope scope) {
			final Map<Integer, ReferenceKey> keys = seed(scope, true);
			final ReferenceKey edited = keys.get(FIRST_RANK);
			final ReferenceKey replacement = new ReferenceKey(LINKS, TARGET, -1);

			upsert(
				editRank(edited, EDITED_RANK),
				new InsertReferenceMutation(replacement),
				editRank(replacement, FIRST_RANK)
			);

			final ReferenceKey inserted = keysByRank().get(FIRST_RANK);
			assertNotNull(inserted, "a reference holds the original rank");
			assertState(
				scope,
				Map.of(
					FIRST_RANK, inserted.internalPrimaryKey(),
					SECOND_RANK, keys.get(SECOND_RANK).internalPrimaryKey(),
					EDITED_RANK, edited.internalPrimaryKey()
				)
			);
		}
	}

	/**
	 * The owner's duplicate references point to the owner itself, so its mirrors live on the same entity.
	 */
	@Nested
	@DisplayName("when the owner references itself")
	class SelfReference {

		/**
		 * A removed self reference briefly takes its sibling's rank while the owner stays in its scope.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("finds the survivor when its removed sibling briefly took its rank")
		void shouldFindSelfReferencingSurvivorWhenRemovedSiblingBrieflyTookItsRank(@Nonnull Scope scope) {
			final Map<Integer, ReferenceKey> keys = seedSelfReference(scope);

			upsert(editRank(keys.get(FIRST_RANK), SECOND_RANK), new RemoveReferenceMutation(keys.get(FIRST_RANK)));

			assertSurvivor(scope, keys.get(SECOND_RANK));
		}

		/**
		 * A removed self reference briefly takes its sibling's rank after a scope move in the same upsert.
		 *
		 * @param source the starting scope of the owner
		 */
		@ParameterizedTest(name = "from {0}")
		@EnumSource(Scope.class)
		@DisplayName("finds the survivor in the destination scope after a move")
		void shouldFindSelfReferencingSurvivorWhenRemovedSiblingBrieflyTookItsRankWhileMoving(
			@Nonnull Scope source
		) {
			final Map<Integer, ReferenceKey> keys = seedSelfReference(source);
			final Scope destination = otherScope(source);

			upsert(
				new SetEntityScopeMutation(destination),
				editRank(keys.get(FIRST_RANK), SECOND_RANK),
				new RemoveReferenceMutation(keys.get(FIRST_RANK))
			);

			assertSurvivor(destination, keys.get(SECOND_RANK));
		}
	}

	/**
	 * No upsert both edits and removes the same reference.
	 */
	@Nested
	@DisplayName("when no upsert both edits and removes one reference")
	class Controls {

		/**
		 * A removal without an edit leaves the survivor and its mirror.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("keeps the survivor and its mirror after a removal alone")
		void shouldKeepSurvivorWhenSiblingIsRemovedWithoutAnEdit(@Nonnull Scope scope) {
			final Map<Integer, ReferenceKey> keys = seed(scope, true);

			upsert(new RemoveReferenceMutation(keys.get(FIRST_RANK)));

			assertSurvivor(scope, keys.get(SECOND_RANK));
		}

		/**
		 * Editing the surviving sibling and removing the other reference in one upsert moves the sibling to its new
		 * rank.
		 *
		 * @param scope the scope of both entities
		 * @param reflected whether the target has a reflected reference to the owner
		 */
		@ParameterizedTest(name = "in {0}, reflected = {1}")
		@MethodSource(SCOPES_AND_REFLECTIONS)
		@DisplayName("keeps the sibling at its new rank when it is edited and the other reference is removed")
		void shouldKeepEditedSiblingWhenOtherReferenceIsRemoved(@Nonnull Scope scope, boolean reflected) {
			final Map<Integer, ReferenceKey> keys = seed(scope, reflected);
			final ReferenceKey sibling = keys.get(SECOND_RANK);

			upsert(editRank(sibling, EDITED_RANK), new RemoveReferenceMutation(keys.get(FIRST_RANK)));

			assertState(scope, Map.of(EDITED_RANK, sibling.internalPrimaryKey()), FIRST_RANK, SECOND_RANK);
		}

		/**
		 * Checks references, mirrors and queries after each of two separate upserts.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("preserves the mirror through an edit and removes it in a later upsert")
		void shouldKeepSurvivorWhenEditAndRemovalAreInSeparateUpserts(@Nonnull Scope scope) {
			final Map<Integer, ReferenceKey> keys = seed(scope, true);
			final ReferenceKey edited = keys.get(FIRST_RANK);
			final ReferenceKey survivor = keys.get(SECOND_RANK);

			upsert(editRank(edited, EDITED_RANK));

			assertState(
				scope,
				Map.of(EDITED_RANK, edited.internalPrimaryKey(), SECOND_RANK, survivor.internalPrimaryKey()),
				FIRST_RANK
			);

			upsert(new RemoveReferenceMutation(edited));

			assertSurvivor(scope, survivor);
		}

		/**
		 * Deleting the owner removes the mirrors of all its duplicate references and every rank it indexed.
		 *
		 * @param scope the scope of all entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("removes every mirror and indexed rank when the owner is deleted")
		void shouldRemoveAllMirrorsWhenOwnerIsDeleted(@Nonnull Scope scope) {
			seed(scope, true);

			assertTrue(deleteOwner(), "the owner existed");

			assertOwnerGone(scope);
		}
	}

	/**
	 * Defines the reference and optionally its reflection, then stores the owner with two duplicates to the target.
	 * The reflected fixture retains a third reference to a different target, as in the original mirror reproduction.
	 *
	 * @param scope the starting scope of all entities
	 * @param reflected whether to add the mirror schema
	 * @return the owner's references to the target, keyed by rank
	 */
	@Nonnull
	private Map<Integer, ReferenceKey> seed(@Nonnull Scope scope, boolean reflected) {
		this.targetType = PEER;
		this.targetPrimaryKey = TARGET;
		defineSchema(PEER, reflected);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(NODE, OWNER).setScope(scope).upsertVia(session);
			session.createNewEntity(PEER, TARGET).setScope(scope).upsertVia(session);
			final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
			owner.setOrUpdateReference(LINKS, TARGET, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK));
			owner.setOrUpdateReference(LINKS, TARGET, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK));
			if (reflected) {
				session.createNewEntity(PEER, OTHER).setScope(scope).upsertVia(session);
				owner.setOrUpdateReference(LINKS, OTHER, ref -> false, ref -> ref.setAttribute(RANK, OTHER_RANK));
			}
			owner.upsertVia(session);
		});
		if (reflected) {
			this.otherLink = this.evita.queryCatalog(TEST_CATALOG, session -> {
				return keysByRank(session, OTHER).get(OTHER_RANK);
			});
		}
		return seededKeys();
	}

	/**
	 * Defines the reference from the owner to itself with its reflection, then stores the owner with two duplicates.
	 *
	 * @param scope the starting scope of the owner
	 * @return the owner's references to itself, keyed by rank
	 */
	@Nonnull
	private Map<Integer, ReferenceKey> seedSelfReference(@Nonnull Scope scope) {
		this.targetType = NODE;
		this.targetPrimaryKey = OWNER;
		defineSchema(NODE, true);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(NODE, OWNER).setScope(scope).upsertVia(session);
			final EntityBuilder owner = fetch(session, NODE, OWNER).openForWrite();
			owner.setOrUpdateReference(LINKS, OWNER, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK));
			owner.setOrUpdateReference(LINKS, OWNER, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK));
			owner.upsertVia(session);
		});
		return seededKeys();
	}

	/**
	 * Defines the duplicate reference from the owner's collection and optionally its reflection on the target.
	 *
	 * @param targetType the collection the reference points to
	 * @param reflected whether to add the mirror schema to the target collection
	 */
	private void defineSchema(@Nonnull String targetType, boolean reflected) {
		final Cardinality cardinality = Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			if (!NODE.equals(targetType)) {
				session.defineEntitySchema(targetType).withoutGeneratedPrimaryKey().updateVia(session);
			}
			session.defineEntitySchema(NODE)
				.withoutGeneratedPrimaryKey()
				.withReferenceToEntity(
					LINKS, targetType, cardinality,
					ref -> ref.indexedForFilteringInScope(Scope.values())
						.withAttribute(
							RANK, Integer.class, attr -> attr.filterableInScope(Scope.values()).representative()
						)
				)
				.updateVia(session);
			if (reflected) {
				session.defineEntitySchema(targetType)
					.withReflectedReferenceToEntity(
						MIRRORS, NODE, LINKS,
						ref -> ref.withCardinality(cardinality)
							.withAttributesInherited()
							.indexedForFilteringInScope(Scope.values())
					)
					.updateVia(session);
			}
		});
	}

	/**
	 * Loads the seeded references and fails the setup unless both expected ranks are present.
	 *
	 * @return the owner's references to the target, keyed by rank
	 */
	@Nonnull
	private Map<Integer, ReferenceKey> seededKeys() {
		final Map<Integer, ReferenceKey> keys = keysByRank();
		assertEquals(Set.of(FIRST_RANK, SECOND_RANK), keys.keySet(), "the fixture ranks two references to the target");
		return keys;
	}

	/**
	 * Submits mutations in the given order. The entity builder discards attribute edits for a removed reference.
	 *
	 * @param mutations the exact sequence to submit to the engine
	 */
	private void upsert(@Nonnull LocalMutation<?, ?>... mutations) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.upsertEntity(new EntityUpsertMutation(NODE, OWNER, EntityExistence.MUST_EXIST, mutations));
		});
	}

	/**
	 * Closes evitaDB and starts it again over the same folders, waiting until the catalog is loaded, so the following
	 * checks read the persisted state.
	 */
	private void reopen() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Deletes the owner entity.
	 *
	 * @return whether the owner existed
	 */
	private boolean deleteOwner() {
		return this.evita.updateCatalog(TEST_CATALOG, session -> {
			return session.deleteEntity(NODE, OWNER);
		});
	}

	/**
	 * Checks the identity and rank of the survivor, its mirror, and the absence of the removed ranks from queries.
	 *
	 * @param scope the owner's final scope
	 * @param survivor the stored key of the reference ranked 20
	 */
	private void assertSurvivor(@Nonnull Scope scope, @Nonnull ReferenceKey survivor) {
		assertState(scope, Map.of(SECOND_RANK, survivor.internalPrimaryKey()), FIRST_RANK, EDITED_RANK);
	}

	/**
	 * Checks persisted references and the peer's mirrors by rank and key, and positive and negative index lookups.
	 * The absent ranks are checked in the index only; `expectedKeys` already pins every stored reference. The
	 * reflected fixture's reference to the other target is checked as well.
	 *
	 * @param scope the owner's final scope
	 * @param expectedKeys the expected owner reference internal keys by rank
	 * @param absentRanks ranks that must no longer match the owner in the index
	 */
	private void assertState(@Nonnull Scope scope, @Nonnull Map<Integer, Integer> expectedKeys, int... absentRanks) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			final SealedEntity peer = fetch(session, this.targetType, this.targetPrimaryKey);
			final Map<Integer, Integer> expectedMirrors = peer.getSchema().getReference(MIRRORS).isPresent()
				? expectedKeys
				: Map.of();
			assertAll(
				() -> assertEquals(
					expectedKeys,
					internalKeysByRank(keysByRank(session, this.targetPrimaryKey)),
					"the owner keeps the expected reference keys and ranks"
				),
				() -> assertEquals(
					expectedMirrors, mirrorKeysByRank(peer), "the peer keeps the expected mirror keys and ranks"
				),
				() -> assertAll(
					expectedKeys.keySet().stream().sorted()
						.map(rank -> () -> assertEquals(
							List.of(OWNER), ownersWithRank(session, scope, rank), "indexed rank " + rank
						))
				),
				() -> {
					for (final int rank : absentRanks) {
						assertEquals(List.of(), ownersWithRank(session, scope, rank), "removed rank " + rank);
					}
				},
				() -> assertOtherLinkIntact(session, scope)
			);
			return null;
		});
	}

	/**
	 * Checks that the reflected fixture's reference to the other target keeps its key, rank, mirror and index entry.
	 * Does nothing in fixtures without that reference.
	 *
	 * @param session the session to read with
	 * @param scope the owner's final scope
	 */
	private void assertOtherLinkIntact(@Nonnull EvitaSessionContract session, @Nonnull Scope scope) {
		final ReferenceKey expected = this.otherLink;
		if (expected == null) {
			return;
		}
		assertAll(
			() -> assertEquals(
				Map.of(OTHER_RANK, expected.internalPrimaryKey()),
				internalKeysByRank(keysByRank(session, OTHER)),
				"the owner keeps its reference to the other target"
			),
			() -> assertEquals(
				Map.of(OTHER_RANK, expected.internalPrimaryKey()),
				mirrorKeysByRank(fetch(session, PEER, OTHER)),
				"the other target keeps its mirror"
			),
			() -> assertEquals(List.of(OWNER), ownersWithRank(session, scope, OTHER_RANK), "indexed rank " + OTHER_RANK)
		);
	}

	/**
	 * Checks that the owner, every mirror of its references and every rank it indexed are gone.
	 *
	 * @param scope the scope the owner was deleted in
	 */
	private void assertOwnerGone(@Nonnull Scope scope) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertAll(
				() -> assertTrue(session.getEntity(NODE, OWNER, Scope.values()).isEmpty(), "the owner is deleted"),
				() -> assertEquals(
					Map.of(), mirrorKeysByRank(fetch(session, PEER, TARGET)), "the target has no mirror"
				),
				() -> assertEquals(
					Map.of(), mirrorKeysByRank(fetch(session, PEER, OTHER)), "the other has no mirror"
				),
				() -> {
					for (final int rank : new int[]{FIRST_RANK, SECOND_RANK, OTHER_RANK}) {
						assertEquals(List.of(), ownersWithRank(session, scope, rank), "deleted rank " + rank);
					}
				}
			);
			return null;
		});
	}

	/**
	 * Loads the stored keys of the owner's references to the target, keyed by their current rank.
	 *
	 * @return the owner-side reference keys by rank, without the target's mirrors
	 */
	@Nonnull
	private Map<Integer, ReferenceKey> keysByRank() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return keysByRank(session, this.targetPrimaryKey);
		});
	}

	/**
	 * Loads the owner's references to one target directly from storage. Two references sharing a rank fail the test.
	 *
	 * @param session the session to read with
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @return the reference keys by rank
	 */
	@Nonnull
	private static Map<Integer, ReferenceKey> keysByRank(@Nonnull EvitaSessionContract session, int targetPrimaryKey) {
		return fetch(session, NODE, OWNER).getReferences(LINKS, targetPrimaryKey).stream()
			.collect(
				Collectors.toMap(
					ref -> ref.getAttribute(RANK),
					ReferenceContract::getReferenceKey,
					(first, second) -> fail("references " + first + " and " + second + " share one rank")
				)
			);
	}

	/**
	 * Reduces reference keys by rank to their internal primary keys.
	 *
	 * @param keys the reference keys by rank
	 * @return the internal primary keys by rank
	 */
	@Nonnull
	private static Map<Integer, Integer> internalKeysByRank(@Nonnull Map<Integer, ReferenceKey> keys) {
		return keys.entrySet().stream()
			.collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().internalPrimaryKey()));
	}

	/**
	 * Loads the mirrors an entity holds for the owner, keyed by their inherited rank. Two mirrors sharing a rank fail
	 * the test.
	 *
	 * @param entity the entity holding the mirrors
	 * @return the internal primary keys of the mirrors by rank
	 */
	@Nonnull
	private static Map<Integer, Integer> mirrorKeysByRank(@Nonnull SealedEntity entity) {
		return entity.getReferences(MIRRORS, OWNER).stream()
			.collect(
				Collectors.toMap(
					ref -> ref.getAttribute(RANK),
					ref -> ref.getReferenceKey().internalPrimaryKey(),
					(first, second) -> fail("mirrors " + first + " and " + second + " share one rank")
				)
			);
	}

	/**
	 * Queries the reference index for owners with the given rank in the chosen scope.
	 *
	 * @param session the session to query with
	 * @param inScope the scope to query
	 * @param rank the rank to filter by
	 * @return the primary keys of the matching owners
	 */
	@Nonnull
	private static List<Integer> ownersWithRank(
		@Nonnull EvitaSessionContract session,
		@Nonnull Scope inScope,
		int rank
	) {
		return session.queryListOfEntityReferences(
				query(collection(NODE), filterBy(scope(inScope), referenceHaving(LINKS, attributeEquals(RANK, rank))))
			)
			.stream()
			.map(EntityReferenceContract::getPrimaryKey)
			.toList();
	}

	/**
	 * Fetches a stored entity and its references in either scope.
	 *
	 * @param session the session to read with
	 * @param type the entity type
	 * @param pk the primary key
	 * @return the entity with reference attributes
	 */
	@Nonnull
	private static SealedEntity fetch(@Nonnull EvitaSessionContract session, @Nonnull String type, int pk) {
		return session.getEntity(type, pk, Scope.values(), referenceContentAllWithAttributes()).orElseThrow();
	}

	/**
	 * Creates a raw representative attribute mutation for one concrete reference key.
	 *
	 * @param key the reference to edit
	 * @param rank the new rank
	 * @return the attribute mutation
	 */
	@Nonnull
	private static ReferenceAttributeMutation editRank(@Nonnull ReferenceKey key, int rank) {
		return new ReferenceAttributeMutation(key, new UpsertAttributeMutation(RANK, rank));
	}

	/**
	 * Returns the scope the owner moves to.
	 *
	 * @param source the starting scope
	 * @return the other scope
	 */
	@Nonnull
	private static Scope otherScope(@Nonnull Scope source) {
		return source == Scope.LIVE ? Scope.ARCHIVED : Scope.LIVE;
	}

	/**
	 * Runs each collision case in both scopes with and without a reflected reference.
	 *
	 * @return each owner scope paired with each reflection setting
	 */
	@Nonnull
	private static Stream<Arguments> scopesAndReflections() {
		return Stream.of(Scope.values())
			.flatMap(scope -> Stream.of(Arguments.of(scope, false), Arguments.of(scope, true)));
	}
}
