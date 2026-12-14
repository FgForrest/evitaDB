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
import io.evitadb.api.exception.UniqueValueViolationException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.dataInLocalesAll;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.api.query.QueryConstraints.referenceHaving;
import static io.evitadb.api.query.QueryConstraints.scope;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the scope, reference rows, and write order produced by a single entity editor upsert.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Reflected references in a scope-changing upsert")
@Tag(CONTRACT)
@Tag(INDEXING)
@Tag(REFERENCE)
class ReflectedReferenceScopeChangeUpsertTest implements EvitaTestSupport {
	/** Collection holding the primary reference. */
	private static final String OWNER = "Owner";
	/** Collection holding the mirror. */
	private static final String TARGET = "Target";
	/** Primary reference on the owner. */
	private static final String LINKS = "links";
	/** Reflected reference on the target. */
	private static final String OWNERS = "owners";
	/** Attribute inherited by the mirror. */
	private static final String LABEL = "label";
	/** Owner attribute used in uniqueness checks. */
	private static final String CODE = "code";
	/** Localized owner attribute that introduces a locale. */
	private static final String TITLE = "title";
	/** Owner moved by the test. */
	private static final int OWNER_PK = 1;
	/** Target of the edited or inserted reference. */
	private static final int CHANGED_TARGET = 10;
	/** Target of the retained reference. */
	private static final int SURVIVING_TARGET = 11;

	/** Isolated storage and temporary paths for the current case. */
	private TestPaths paths;
	/** Embedded engine serving the current case. */
	private Evita evita;

	/** Opens a fresh embedded catalog for the current case. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReflectedReferenceScopeChangeUpsertTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/** Closes the engine and clears the fixture files. */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/** Scope coverage of the mirror index, with the primary indexed in both scopes. */
	private enum Indexing {
		/** Keeps the mirror indexed when the owner moves either way. */
		BOTH,
		/** Keeps the mirror indexed only while both ends are live. */
		LIVE_ONLY,
		/** Keeps the mirror indexed only while both ends are archived. */
		ARCHIVED_ONLY;

		/**
		 * @return scopes assigned to the mirror's index
		 */
		@Nonnull
		Scope[] scopes() {
			return switch (this) {
				case BOTH -> Scope.values();
				case LIVE_ONLY -> new Scope[] {Scope.LIVE};
				case ARCHIVED_ONLY -> new Scope[] {Scope.ARCHIVED};
			};
		}

		/**
		 * @return scope in which the fixture's target entities are created
		 */
		@Nonnull
		Scope targetScope() {
			return this == ARCHIVED_ONLY ? Scope.ARCHIVED : Scope.LIVE;
		}

		/**
		 * @param ownerScope scope of the primary holder after the upsert
		 * @return whether the indexed scopes allow the mirror to be maintained
		 */
		boolean visible(@Nonnull Scope ownerScope) {
			return this == BOTH || targetScope() == ownerScope;
		}
	}

	/** Change applied on the same editor as the scope change. */
	private enum Edit {
		/** Drops the existing primary and its mirror. */
		REMOVE,
		/** Adds a primary for a target that had no link. */
		INSERT,
		/** Removes and sets the link on the same editor. */
		REPLACE,
		/** Changes the label inherited by the mirror. */
		REFERENCE_ATTRIBUTE,
		/** Changes the owner while preserving both references. */
		ENTITY_ATTRIBUTE
	}

	/** Reference edits. */
	@Nested
	@DisplayName("Reference edits")
	class ReferenceEditsTest {
		/**
		 * @return all source scopes, mirror index configurations and editor operations, each with and without a move
		 */
		@Nonnull
		static Stream<Arguments> builderCases() {
			return Stream.of(Scope.values()).flatMap(source ->
				Stream.of(Indexing.values()).flatMap(indexing ->
					Stream.of(Edit.values()).flatMap(edit ->
						Stream.of(true, false).map(move -> Arguments.of(source, indexing, edit, move))
					)
				)
			);
		}

		/**
		 * Verifies reference cardinality, inherited values, the shared keys and the reference indexes after an editor
		 * edits the owner's references, either together with a scope change or with the owner staying in its scope.
		 * The surviving primary keeps its key in every case.
		 *
		 * @param source scope the owner starts in
		 * @param indexing scope coverage of the mirror
		 * @param edit change applied by the same editor
		 * @param move whether the same upsert moves the owner to the other scope
		 */
		@DisplayName("Maintains the primary and visible mirror when editing with or without a scope change")
		@ParameterizedTest(name = "{0}, {1}, {2}, move {3}")
		@MethodSource("builderCases")
		void shouldMaintainReflectedReferenceWhenEditingWithOrWithoutScopeChange(
			@Nonnull Scope source, @Nonnull Indexing indexing, @Nonnull Edit edit, boolean move
		) {
			definePair(indexing, null, false);
			seedPair(source, indexing.targetScope(), edit != Edit.INSERT, false);
			final Scope destination = move ? other(source) : source;
			final int survivingKey = ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(
				TEST_CATALOG, session -> {
					final SealedEntity owner = load(session, OWNER, OWNER_PK);
					final boolean visibleBefore = indexing.visible(source);
					verifyRelation(session, owner, CHANGED_TARGET, edit != Edit.INSERT, visibleBefore, "old");
					verifyRelation(session, owner, SURVIVING_TARGET, true, visibleBefore, "survives");
					return owner.getReference(LINKS, SURVIVING_TARGET).orElseThrow().getReferenceKey()
						.internalPrimaryKey();
				}
			);

			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = load(session, OWNER, OWNER_PK).openForWrite();
				if (move) {
					owner.setScope(destination);
				}
				switch (edit) {
					case REMOVE -> owner.removeReference(LINKS, CHANGED_TARGET);
					case INSERT -> setLabel(owner, CHANGED_TARGET, "new");
					case REPLACE -> setLabel(owner.removeReference(LINKS, CHANGED_TARGET), CHANGED_TARGET, "new");
					case REFERENCE_ATTRIBUTE ->
						owner.updateReference(LINKS, CHANGED_TARGET, ref -> ref.setAttribute(LABEL, "new"));
					case ENTITY_ATTRIBUTE -> owner.setAttribute(CODE, "new");
				}
				owner.upsertVia(session);
			});

			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = load(session, OWNER, OWNER_PK);
				final boolean changedRelationExists = edit != Edit.REMOVE;
				final boolean visible = indexing.visible(destination);
				final String label = edit == Edit.ENTITY_ATTRIBUTE ? "old" : "new";
				final Scope targetScope = indexing.targetScope();
				assertAll(
					() -> assertEquals(destination, owner.getScope()),
					() -> assertEquals(edit == Edit.ENTITY_ATTRIBUTE ? "new" : "old", owner.getAttribute(CODE)),
					() -> assertEquals(changedRelationExists ? 2 : 1, owner.getReferences(LINKS).size()),
					() -> assertEquals(
						survivingKey,
						owner.getReference(LINKS, SURVIVING_TARGET).orElseThrow().getReferenceKey()
							.internalPrimaryKey(),
						"surviving primary key"
					),
					() -> verifyRelation(session, owner, CHANGED_TARGET, changedRelationExists, visible, label),
					() -> verifyRelation(session, owner, SURVIVING_TARGET, true, visible, "survives"),
					() -> verifyIndexedRelation(
						session, destination, CHANGED_TARGET, targetScope, changedRelationExists, visible
					),
					() -> verifyIndexedRelation(session, destination, SURVIVING_TARGET, targetScope, true, visible)
				);
				return null;
			});
		}
	}

	/** Attribute checks and write order. */
	@Nested
	@DisplayName("Attribute checks and write order")
	class AttributeOrderTest {
		/**
		 * On ingress, the old value is held in the destination. On egress, the new value is held in the source.
		 * The builder moves first and then upserts the value, so ingress is refused and egress commits. A refused
		 * upsert publishes nothing: the owner, its references and the entity holding the value stay as they were.
		 *
		 * @param source scope the owner leaves
		 * @param uniqueScope scope in which the attribute is unique
		 * @param insertReference whether the same upsert also inserts a primary reference
		 */
		@DisplayName("Enforces uniqueness in the scope where the editor writes the value")
		@ParameterizedTest(name = "{0}, indexed {1}, also insert reference {2}")
		@CsvSource({
			"ARCHIVED,LIVE,false", "ARCHIVED,LIVE,true", "LIVE,ARCHIVED,false", "LIVE,ARCHIVED,true",
			"LIVE,LIVE,false", "LIVE,LIVE,true", "ARCHIVED,ARCHIVED,false", "ARCHIVED,ARCHIVED,true"
		})
		void shouldEnforceUniquenessWhenEditingAttributeAcrossScopes(
			@Nonnull Scope source, @Nonnull Scope uniqueScope, boolean insertReference
		) {
			definePair(Indexing.BOTH, uniqueScope, false);
			seedPair(source, Scope.LIVE, false, false);
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(OWNER, 2).setScope(uniqueScope)
					.setAttribute(CODE, source == uniqueScope ? "new" : "old").upsertVia(session);
			});
			final Evita engine = ReflectedReferenceScopeChangeUpsertTest.this.evita;
			final Runnable write = () -> engine.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = load(session, OWNER, OWNER_PK).openForWrite()
					.setScope(other(source)).setAttribute(CODE, "new");
				if (insertReference) {
					setLabel(owner, CHANGED_TARGET, "new");
				}
				owner.upsertVia(session);
			});
			if (source != uniqueScope) {
				final UniqueValueViolationException refusal =
					assertThrows(UniqueValueViolationException.class, write::run);
				assertTrue(refusal.getMessage().contains("`" + CODE + "`"), refusal.getMessage());
				ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					final SealedEntity owner = load(session, OWNER, OWNER_PK);
					final SealedEntity holder = load(session, OWNER, 2);
					assertAll(
						() -> assertEquals(source, owner.getScope()),
						() -> assertEquals("old", owner.getAttribute(CODE)),
						() -> verifyRelation(session, owner, CHANGED_TARGET, false, true, "new"),
						() -> verifyRelation(session, owner, SURVIVING_TARGET, true, true, "survives"),
						() -> assertEquals(uniqueScope, holder.getScope()),
						() -> assertEquals("old", holder.getAttribute(CODE))
					);
					return null;
				});
			} else {
				write.run();
				ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
					final SealedEntity owner = load(session, OWNER, OWNER_PK);
					assertEquals(other(source), owner.getScope());
					assertEquals("new", owner.getAttribute(CODE));
					verifyRelation(session, owner, CHANGED_TARGET, insertReference, true, "new");
					return null;
				});
			}
		}

		/**
		 * Removes the conflicting value before the destination index can enforce uniqueness.
		 *
		 * @param destination scope enforcing uniqueness
		 * @param insertReference whether the upsert also inserts a reference
		 */
		@DisplayName("Removes the conflicting value before the destination index can enforce uniqueness")
		@ParameterizedTest
		@CsvSource({"LIVE,false", "LIVE,true", "ARCHIVED,false", "ARCHIVED,true"})
		void shouldRemoveConflictingValueWhenEnteringItsUniqueScope(
			@Nonnull Scope destination, boolean insertReference
		) {
			definePair(Indexing.BOTH, destination, false);
			seedPair(other(destination), Scope.LIVE, false, false);
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(OWNER, 2).setScope(destination).setAttribute(CODE, "old").upsertVia(session);
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = load(session, OWNER, OWNER_PK).openForWrite()
					.setScope(destination).removeAttribute(CODE);
				if (insertReference) {
					setLabel(owner, CHANGED_TARGET, "new");
				}
				owner.upsertVia(session);
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = load(session, OWNER, OWNER_PK);
				assertEquals(destination, owner.getScope());
				assertNull(owner.getAttribute(CODE));
				verifyRelation(session, owner, CHANGED_TARGET, insertReference, true, "new");
				return null;
			});
		}

		/**
		 * Supplies a required localized reference value on the editor that introduces the locale.
		 *
		 * @param source scope the owner leaves
		 */
		@DisplayName("Supplies a required localized reference value on the editor that introduces the locale")
		@ParameterizedTest
		@CsvSource({"LIVE", "ARCHIVED"})
		void shouldAcceptRequiredLocalizedReferenceValueWhenAddingLocale(@Nonnull Scope source) {
			definePair(Indexing.BOTH, null, true);
			seedPair(source, Scope.LIVE, false, true);
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				load(session, OWNER, OWNER_PK).openForWrite().setScope(other(source))
					.setAttribute(TITLE, Locale.ENGLISH, "English title")
					.updateReference(
						LINKS, SURVIVING_TARGET, ref -> ref.setAttribute(LABEL, Locale.ENGLISH, "English label")
					)
					.upsertVia(session);
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = load(session, OWNER, OWNER_PK);
				assertEquals(other(source), owner.getScope());
				assertEquals("English title", owner.getAttribute(TITLE, Locale.ENGLISH));
				assertEquals("English label", owner.getReferences(LINKS, SURVIVING_TARGET).iterator().next()
					.getAttribute(LABEL, Locale.ENGLISH));
				return null;
			});
		}

		/**
		 * Moves the owner before writing a value that would conflict only in the source index.
		 *
		 * @param source scope where the reference attribute is unique
		 */
		@DisplayName("Moves the owner before writing a value that would conflict only in the source index")
		@ParameterizedTest
		@CsvSource({"LIVE", "ARCHIVED"})
		void shouldWriteReferenceValueWhenConflictIsOnlyInSourceScope(@Nonnull Scope source) {
			final Scope destination = other(source);
			definePair(Indexing.BOTH, null, false, source);
			seedPair(source, destination, true, false);
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder blocker = session.createNewEntity(OWNER, 2).setScope(source)
					.setAttribute(CODE, "blocker");
				setLabel(blocker, CHANGED_TARGET, "new");
				blocker.upsertVia(session);
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				load(session, OWNER, OWNER_PK).openForWrite().setScope(destination)
					.updateReference(LINKS, CHANGED_TARGET, ref -> ref.setAttribute(LABEL, "new"))
					.upsertVia(session);
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner = load(session, OWNER, OWNER_PK);
				assertEquals(destination, owner.getScope());
				verifyRelation(session, owner, CHANGED_TARGET, true, true, "new");
				return null;
			});
		}
	}

	/** Entity revision and publication. */
	@Nested
	@DisplayName("Entity revision and publication")
	class PublicationTest {
		/**
		 * Verifies that a scope change and a reference insert publish one owner revision and one WAL upsert.
		 */
		@Test
		@DisplayName("Publishes one revision and one WAL upsert when moving and inserting a reference")
		void shouldPublishOneRevisionWhenMovingAndInsertingReference() {
			definePair(Indexing.BOTH, null, false);
			seedPair(Scope.LIVE, Scope.LIVE, false, false);
			final Evita engine = ReflectedReferenceScopeChangeUpsertTest.this.evita;
			final int before = engine.queryCatalog(TEST_CATALOG, session -> {
				return load(session, OWNER, OWNER_PK).version();
			});
			final long beforeCatalog = engine.queryCatalog(TEST_CATALOG, EvitaSessionContract::getCatalogVersion);
			final SealedEntity returned = engine.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = load(session, OWNER, OWNER_PK).openForWrite().setScope(Scope.ARCHIVED);
				setLabel(owner, CHANGED_TARGET, "new");
				return session.upsertAndFetchEntity(
					owner, attributeContentAll(), referenceContentAllWithAttributes()
				);
			});
			final Catalog catalog = (Catalog) ReflectedReferenceScopeChangeUpsertTest.this.evita
				.getCatalogInstance(TEST_CATALOG).orElseThrow();
			try (Stream<CatalogBoundMutation> wal =
				     catalog.getPersistenceService().getCommittedMutationStream(beforeCatalog + 1)) {
				assertEquals(1L, wal.filter(mutation -> mutation instanceof EntityUpsertMutation).count());
			}
			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity stored = load(session, OWNER, OWNER_PK);
				assertEquals(Scope.ARCHIVED, returned.getScope());
				assertEquals(before + 1, stored.version());
				assertEquals(stored.version(), returned.version());
				assertEquals(1, returned.getReferences(LINKS, CHANGED_TARGET).size());
				verifyRelation(session, stored, CHANGED_TARGET, true, true, "new");
				try (Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
					ChangeCatalogCaptureRequest.builder().sinceVersion(beforeCatalog + 1)
						.content(ChangeCaptureContent.BODY).build()
				)) {
					assertEquals(
						1L, history.filter(event -> OWNER.equals(event.entityType()) &&
							event.body() instanceof EntityUpsertMutation).count()
					);
				}
				return null;
			});
		}

		/**
		 * @return both existence expectations of the creating upsert, for every mirror index configuration
		 */
		@Nonnull
		static Stream<Arguments> archiveCreationCases() {
			return Stream.of(false, true).flatMap(mayExist ->
				Stream.of(Indexing.values()).map(indexing -> Arguments.of(mayExist, indexing))
			);
		}

		/**
		 * Checks revision, inherited values and reflected keys when the initial scope is archived. The mirror exists
		 * only when its indexed scopes maintain the relation of an archived owner.
		 *
		 * @param mayExist whether the upsert allows the entity to exist already
		 * @param indexing scope coverage of the mirror
		 */
		@DisplayName("Creates the owner directly in archive at revision one")
		@ParameterizedTest(name = "may exist {0}, {1}")
		@MethodSource("archiveCreationCases")
		void shouldCreateOneRevisionWhenInitialScopeIsArchive(boolean mayExist, @Nonnull Indexing indexing) {
			definePair(indexing, null, false);
			seedPair(Scope.LIVE, indexing.targetScope(), false, false);
			ReflectedReferenceScopeChangeUpsertTest.this.evita.updateCatalog(TEST_CATALOG, session -> {
				final EntityBuilder owner = session.createNewEntity(OWNER, 3).setScope(Scope.ARCHIVED)
					.setAttribute(CODE, "created");
				setLabel(owner, CHANGED_TARGET, "new");
				if (mayExist) {
					final EntityMutation mutation = owner.toMutation().orElseThrow();
					session.upsertEntity(
						new EntityUpsertMutation(OWNER, 3, EntityExistence.MAY_EXIST, mutation.getLocalMutations())
					);
				} else {
					owner.upsertVia(session);
				}
			});
			ReflectedReferenceScopeChangeUpsertTest.this.evita.queryCatalog(TEST_CATALOG, session -> {
				final SealedEntity created = load(session, OWNER, 3);
				assertEquals(Scope.ARCHIVED, created.getScope());
				assertEquals(1, created.version());
				final ReferenceContract primary = created.getReference(LINKS, CHANGED_TARGET).orElseThrow();
				assertEquals("new", primary.getAttribute(LABEL));
				final Collection<ReferenceContract> mirrors = load(session, TARGET, CHANGED_TARGET)
					.getReferences(OWNERS, 3);
				if (indexing.visible(Scope.ARCHIVED)) {
					assertEquals(1, mirrors.size(), "mirror rows");
					final ReferenceContract mirror = mirrors.iterator().next();
					assertEquals(
						primary.getReferenceKey().internalPrimaryKey(), mirror.getReferenceKey().internalPrimaryKey()
					);
					assertEquals("new", mirror.getAttribute(LABEL));
				} else {
					assertEquals(0, mirrors.size(), "mirror rows");
				}
				return null;
			});
		}
	}

	/**
	 * Defines both ends with no uniqueness constraint on the reference attribute.
	 *
	 * @param indexing mirror index configuration
	 * @param uniqueScope scope with a unique owner code, or null
	 * @param localized whether the inherited reference label is localized
	 */
	private void definePair(@Nonnull Indexing indexing, @Nullable Scope uniqueScope, boolean localized) {
		definePair(indexing, uniqueScope, localized, null);
	}

	/**
	 * Defines the primary link and the mirror, including their attribute constraints.
	 *
	 * @param indexing mirror index configuration
	 * @param uniqueScope scope with a unique owner code, or null
	 * @param localized whether the inherited reference label is localized
	 * @param uniqueReferenceScope scope with a unique reference label, or null
	 */
	private void definePair(
		@Nonnull Indexing indexing,
		@Nullable Scope uniqueScope,
		boolean localized,
		@Nullable Scope uniqueReferenceScope
	) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(TARGET).withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH).updateVia(session);
			session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute(CODE, String.class, attr -> {
					attr.nullable();
					if (uniqueScope != null) {
						attr.uniqueInScope(uniqueScope);
					}
				})
				.withAttribute(TITLE, String.class, attr -> attr.localized().nullable())
				.withReferenceToEntity(LINKS, TARGET, Cardinality.ZERO_OR_MORE, ref -> {
					if (uniqueReferenceScope == null) {
						ref.indexedForFilteringInScope(Scope.values());
					} else {
						ref.indexedForFilteringAndPartitioningInScope(Scope.values());
					}
					ref.withAttribute(LABEL, String.class, attr -> {
						if (localized) {
							attr.localized();
						}
						if (uniqueReferenceScope != null) {
							attr.uniqueInScope(uniqueReferenceScope);
						}
					});
				})
				.updateVia(session);
			session.defineEntitySchema(TARGET).withReflectedReferenceToEntity(OWNERS, OWNER, LINKS, ref ->
				ref.withAttributesInherited().indexedForFilteringInScope(indexing.scopes())
			).updateVia(session);
		});
	}

	/**
	 * Writes the reference fixtures, then puts the catalog into transactional mode.
	 *
	 * @param source initial scope of the owner
	 * @param targetScope scope of both target entities
	 * @param changedRelationExists whether the edited-target link is present before the upsert
	 * @param localized whether labels will be supplied by a later localized write
	 */
	private void seedPair(
		@Nonnull Scope source, @Nonnull Scope targetScope, boolean changedRelationExists, boolean localized
	) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.createNewEntity(TARGET, CHANGED_TARGET).setScope(targetScope).upsertVia(session);
			session.createNewEntity(TARGET, SURVIVING_TARGET).setScope(targetScope).upsertVia(session);
			session.createNewEntity(OWNER, OWNER_PK).setScope(source).setAttribute(CODE, "old").upsertVia(session);
			final EntityBuilder owner = load(session, OWNER, OWNER_PK).openForWrite();
			if (localized) {
				owner.setReference(LINKS, SURVIVING_TARGET);
			} else {
				setLabel(owner, SURVIVING_TARGET, "survives");
				if (changedRelationExists) {
					setLabel(owner, CHANGED_TARGET, "old");
				}
			}
			owner.upsertVia(session);
		});
		this.evita.makeCatalogAlive(TEST_CATALOG);
	}

	/**
	 * Verifies row counts, shared keys and inherited values for one relation.
	 *
	 * @param session session reading the same catalog revision as the owner
	 * @param owner owner with fetched primary references
	 * @param target primary key of the related entity
	 * @param exists whether the owner has a primary row for the target
	 * @param visible whether the scope rule permits a mirror
	 * @param label expected value of each surviving label
	 */
	private static void verifyRelation(
		@Nonnull EvitaSessionContract session,
		@Nonnull SealedEntity owner,
		int target,
		boolean exists,
		boolean visible,
		@Nonnull String label
	) {
		final Collection<ReferenceContract> primary = owner.getReferences(LINKS, target);
		final Collection<ReferenceContract> mirror = load(session, TARGET, target).getReferences(OWNERS, OWNER_PK);
		assertEquals(exists ? 1 : 0, primary.size(), "primary rows for target " + target);
		assertEquals(exists && visible ? 1 : 0, mirror.size(), "mirror rows for target " + target);
		if (exists) {
			final ReferenceContract reference = primary.iterator().next();
			assertEquals(label, reference.getAttribute(LABEL));
			if (visible) {
				final ReferenceContract reflected = mirror.iterator().next();
				assertEquals(
					reference.getReferenceKey().internalPrimaryKey(), reflected.getReferenceKey().internalPrimaryKey()
				);
				assertEquals(label, reflected.getAttribute(LABEL));
			}
		}
	}

	/**
	 * Verifies that the reference index of each end finds the relation exactly when its row is expected, so a row
	 * stored without its index entry, or indexed under another key, does not pass unnoticed.
	 *
	 * @param session session reading the same catalog revision as the rows
	 * @param ownerScope scope the owner lives in
	 * @param target primary key of the related entity
	 * @param targetScope scope the related entity lives in, which always indexes the mirror in this fixture
	 * @param exists whether the owner has a primary row for the target
	 * @param visible whether the scope rule permits a mirror
	 */
	private static void verifyIndexedRelation(
		@Nonnull EvitaSessionContract session,
		@Nonnull Scope ownerScope,
		int target,
		@Nonnull Scope targetScope,
		boolean exists,
		boolean visible
	) {
		assertEquals(
			exists ? List.of(OWNER_PK) : List.of(),
			findReferencing(session, OWNER, OWNER_PK, ownerScope, LINKS, target),
			"owner found through the primary reference index for target " + target
		);
		assertEquals(
			exists && visible ? List.of(target) : List.of(),
			findReferencing(session, TARGET, target, targetScope, OWNERS, OWNER_PK),
			"target " + target + " found through the mirror reference index"
		);
	}

	/**
	 * Queries the reference index rather than the stored rows.
	 *
	 * @param session session reading the catalog
	 * @param type collection holding the reference
	 * @param pk primary key of the entity holding the reference
	 * @param scope scope the entity lives in
	 * @param referenceName reference to filter by
	 * @param referencedPk primary key the reference must point to
	 * @return the entity's primary key when the index holds the reference, otherwise an empty list
	 */
	@Nonnull
	private static List<Integer> findReferencing(
		@Nonnull EvitaSessionContract session,
		@Nonnull String type,
		int pk,
		@Nonnull Scope scope,
		@Nonnull String referenceName,
		int referencedPk
	) {
		return session.query(
			query(
				collection(type),
				filterBy(
					scope(scope),
					entityPrimaryKeyInSet(pk),
					referenceHaving(referenceName, entityPrimaryKeyInSet(referencedPk))
				)
			),
			EntityReference.class
		).getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
	}

	/**
	 * Adds a primary link carrying an inherited label.
	 *
	 * @param owner editor receiving the reference
	 * @param target primary key of the referenced entity
	 * @param value label to store
	 */
	private static void setLabel(@Nonnull EntityBuilder owner, int target, @Nonnull String value) {
		owner.setReference(LINKS, target, ref -> ref.setAttribute(LABEL, value));
	}

	/**
	 * Reads an entity with the attributes and references used by the assertions.
	 *
	 * @param session session pinned to the revision to read
	 * @param type collection to read
	 * @param pk primary key to fetch
	 * @return the entity from either scope with its full reference content
	 */
	@Nonnull
	private static SealedEntity load(@Nonnull EvitaSessionContract session, @Nonnull String type, int pk) {
		return session.getEntity(
			type, pk, Scope.values(), attributeContentAll(), dataInLocalesAll(), referenceContentAllWithAttributes()
		).orElseThrow();
	}

	/**
	 * Finds the scope opposite the supplied one.
	 *
	 * @param source scope the entity starts in
	 * @return scope the upsert moves the entity to
	 */
	@Nonnull
	private static Scope other(@Nonnull Scope source) {
		return source == Scope.LIVE ? Scope.ARCHIVED : Scope.LIVE;
	}
}
