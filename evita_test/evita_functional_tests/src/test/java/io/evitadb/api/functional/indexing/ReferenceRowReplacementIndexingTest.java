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

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.core.Evita;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks stored reference rows and index results for both submission orders of a replacement.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Reference row replacement indexing")
@Tag(INDEXING)
@Tag(REFERENCE)
class ReferenceRowReplacementIndexingTest implements EvitaTestSupport {
	private static final String PRODUCT = "Product";
	private static final String PARAMETER = "Parameter";
	private static final String GROUP = "ParameterGroup";
	private static final String PARAMETERS = "parameters";
	private static final String MIRROR = "owners";
	private static final String CODE = "code";

	/**
	 * @return each fixture in warm-up and after going live
	 */
	@Nonnull
	private static Stream<Arguments> scenarios() {
		return Stream.of(Scenario.values())
			.flatMap(scenario -> Stream.of(CatalogState.WARMING_UP, CatalogState.ALIVE)
				.map(state -> Arguments.of(scenario, state)));
	}

	/**
	 * Compares both submission orders on independently seeded catalogs.
	 *
	 * @param scenario the replacement and its fixture
	 * @param state catalog mode during the replacement and deletion
	 */
	@DisplayName("Finds the same rows after replacing and deleting an owner in either order")
	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("scenarios")
	void shouldPreserveQueriesWhenReplacingReference(@Nonnull Scenario scenario, @Nonnull CatalogState state) {
		final List<Snapshot> removalFirst = new ArrayList<>();
		final List<Snapshot> insertFirst = new ArrayList<>();
		assertAll(
			() -> run(scenario, state, true, removalFirst),
			() -> run(scenario, state, false, insertFirst)
		);
		assertEquals(removalFirst, insertFirst);
	}

	/**
	 * Reads the committed mutation history and checks the submitted local mutation order and exact keys.
	 */
	@Test
	@Tag(WAL)
	@DisplayName("Records the submitted order in the WAL")
	void shouldKeepSubmittedOrderInMutationHistory() {
		withEvita(evita -> {
			prepare(evita, Scenario.SAME_GROUP_SHARED, CatalogState.ALIVE);
			final List<LocalMutation<?, ?>> submitted = replace(evita, Scenario.SAME_GROUP_SHARED, false);
			evita.queryCatalog(TEST_CATALOG, session -> {
				try (final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
					ChangeCatalogCaptureRequest.builder()
						.criteria(ChangeCatalogCaptureCriteria.builder().dataArea().build())
						.content(ChangeCaptureContent.BODY)
						.build()
				)) {
					final List<EntityUpsertMutation> upserts = history.map(ChangeCatalogCapture::body)
						.filter(EntityUpsertMutation.class::isInstance)
						.map(EntityUpsertMutation.class::cast)
						.filter(it -> PRODUCT.equals(it.getEntityType()) && Objects.equals(1, it.getEntityPrimaryKey()))
						.toList();
					assertEquals(1, upserts.size());
					final List<? extends LocalMutation<?, ?>> recorded = upserts.getFirst().getLocalMutations();
					assertEquals(submitted.stream().map(Object::getClass).toList(),
						recorded.stream().map(Object::getClass).toList());
					assertEquals(internalKeys(submitted), internalKeys(recorded));
				}
				return null;
			});
		});
	}

	/**
	 * Checks committed queries over a reference indexed only by its entity component.
	 *
	 * @param write the replacement to exercise
	 */
	@DisplayName("Preserves entity-component queries for unique values and deltas")
	@ParameterizedTest(name = "{0}")
	@EnumSource(EntityComponentWrite.class)
	void shouldPreserveEntityComponentQueries(@Nonnull EntityComponentWrite write) {
		final List<Executable> runs = new ArrayList<>(2);
		for (final boolean removalFirst : write.removalFirstOrders()) {
			runs.add(() -> runEntityComponentWrite(write, removalFirst));
		}
		assertAll(runs);
	}

	/**
	 * @param write the fixture and the replacement to apply
	 * @param removalFirst whether to put the old row removal before the new row insertion
	 */
	private void runEntityComponentWrite(@Nonnull EntityComponentWrite write, boolean removalFirst) {
		withEvita(evita -> {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(PARAMETER).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE, ref -> ref
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY)
						.faceted()
						.withAttribute(CODE, String.class, attr -> attr.nullable().unique())
						.withAttribute("n", Integer.class, attr -> attr.nullable().filterable()))
					.updateVia(session);
				session.createNewEntity(PARAMETER, 1).upsertVia(session);
				session.createNewEntity(PARAMETER, 2).upsertVia(session);
				final EntityBuilder owner = session.createNewEntity(PRODUCT, 1);
				if (write == EntityComponentWrite.TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER) {
					session.createNewEntity(PRODUCT, 2).setReference(PARAMETERS, 1, ref -> ref.setAttribute(CODE, "X"))
						.upsertVia(session);
				} else {
					owner.setReference(PARAMETERS, 1, ref -> {
						if (write == EntityComponentWrite.DELTA) {
							ref.setAttribute("n", 100);
						}
					});
				}
				if (write == EntityComponentWrite.TRANSFER_UNIQUE_VALUE) {
					owner.setReference(PARAMETERS, 2, ref -> ref.setAttribute(CODE, "X"));
				}
				owner.upsertVia(session);
			});
			if (write == EntityComponentWrite.DELTA) {
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
			}
			evita.updateCatalog(TEST_CATALOG, session -> {
				final SealedEntity owner =
					session.getEntity(PRODUCT, 1, referenceContentAllWithAttributes()).orElseThrow();
				final List<LocalMutation<?, ?>> edits = new ArrayList<>();
				final ReferenceKey replacement = new ReferenceKey(PARAMETERS, 1, -1);
				final RemoveReferenceMutation remove =
					write == EntityComponentWrite.TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER ?
						null :
						new RemoveReferenceMutation(
							owner.getReferences(PARAMETERS, 1).iterator().next().getReferenceKey()
						);
				if (!removalFirst) {
					edits.add(new InsertReferenceMutation(replacement));
				}
				switch (write) {
					case TRANSFER_UNIQUE_VALUE -> {
						final ReferenceKey second =
							owner.getReferences(PARAMETERS, 2).iterator().next().getReferenceKey();
						edits.add(code(second, "Y"));
						edits.add(code(remove.getReferenceKey(), "X"));
						edits.add(remove);
						if (removalFirst) {
							edits.add(new InsertReferenceMutation(replacement));
						}
					}
					case DELTA -> {
						edits.add(new ReferenceAttributeMutation(replacement, new UpsertAttributeMutation("n", 2)));
						edits.add(delta(replacement));
						edits.add(new ReferenceAttributeMutation(
							remove.getReferenceKey(), new UpsertAttributeMutation("n", 0)
						));
						edits.add(delta(remove.getReferenceKey()));
						edits.add(remove);
					}
					case TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER -> {
						edits.add(new SetEntityScopeMutation(Scope.ARCHIVED));
						final ReferenceKey extra = new ReferenceKey(PARAMETERS, 1, 7);
						edits.add(new InsertReferenceMutation(extra));
						edits.add(code(extra, "X"));
						edits.add(new RemoveReferenceMutation(extra));
					}
					case TRANSIENT_THIRD_ROW -> {
						if (removalFirst) {
							edits.add(remove);
							edits.add(new InsertReferenceMutation(replacement));
						}
						final ReferenceKey extra = new ReferenceKey(PARAMETERS, 1, 7);
						edits.add(code(replacement, "C"));
						edits.add(new InsertReferenceMutation(extra));
						edits.add(code(extra, "D"));
						if (!removalFirst) {
							edits.add(remove);
						}
						edits.add(new RemoveReferenceMutation(extra));
					}
				}
				session.upsertEntity(new EntityUpsertMutation(
					PRODUCT, 1, EntityExistence.MUST_EXIST, edits.toArray(LocalMutation<?, ?>[]::new)
				));
			});
			assertEntityComponentState(evita, write, true);
			deleteOwner(evita);
			assertEntityComponentState(evita, write, false);
		});
	}

	/**
	 * @param key exact key of the edited row
	 * @return the bounded increment of the nullable integer attribute
	 */
	@Nonnull
	private static ReferenceAttributeMutation delta(@Nonnull ReferenceKey key) {
		return new ReferenceAttributeMutation(
			key, new ApplyDeltaAttributeMutation<>("n", null, 1, IntegerNumberRange.between(0, 10))
		);
	}

	/**
	 * @param evita the fixture database with the write or deletion committed
	 * @param write the replacement whose surviving values are being checked
	 * @param ownerPresent whether the owner still exists
	 */
	private static void assertEntityComponentState(
		@Nonnull Evita evita, @Nonnull EntityComponentWrite write, boolean ownerPresent
	) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			final List<Integer> ownerKeys = ownerPresent ? List.of(1) : List.of();
			final Scope scope = write == EntityComponentWrite.TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER ?
				Scope.ARCHIVED : Scope.LIVE;
			final List<Row> expectedRows = ownerPresent ? switch (write) {
				case TRANSFER_UNIQUE_VALUE -> List.of(new Row(1, 1, null, null), new Row(1, 2, null, "Y"));
				case DELTA, TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER -> List.of(new Row(1, 1, null, null));
				case TRANSIENT_THIRD_ROW -> List.of(new Row(1, 1, null, "C"));
			} : List.of();
			assertEquals(expectedRows, rows(session, PRODUCT, PARAMETERS, scope).stream().map(StoredRow::row).toList());
			if (scope == Scope.ARCHIVED) {
				check(session, PRODUCT, scope, entityPrimaryKeyInSet(1), ownerKeys);
				check(session, PRODUCT, Scope.LIVE, referenceHaving(PARAMETERS, attributeEquals(CODE, "X")),
					List.of(2));
				return null;
			}
			check(session, PRODUCT, Scope.LIVE, userFilter(facetHaving(PARAMETERS, entityPrimaryKeyInSet(1))),
				ownerKeys);
			check(session, PRODUCT, Scope.LIVE,
				referenceHaving(PARAMETERS, entityHaving(entityPrimaryKeyInSet(1))), ownerKeys);
			if (write == EntityComponentWrite.DELTA) {
				if (ownerPresent) {
					final SealedEntity owner =
						session.getEntity(PRODUCT, 1, referenceContentAllWithAttributes()).orElseThrow();
					final Integer n = owner.getReferences(PARAMETERS, 1).iterator().next().getAttribute("n");
					assertEquals(3, n);
				}
				for (final int value : new int[]{1, 2, 3, 100}) {
					check(session, PRODUCT, Scope.LIVE, referenceHaving(PARAMETERS, attributeEquals("n", value)),
						value == 3 ? ownerKeys : List.of());
				}
			} else {
				final String survivingCode = write == EntityComponentWrite.TRANSFER_UNIQUE_VALUE ? "Y" : "C";
				for (final String code : List.of("X", "Y", "C", "D")) {
					check(session, PRODUCT, Scope.LIVE, referenceHaving(PARAMETERS, attributeEquals(CODE, code)),
						code.equals(survivingCode) ? ownerKeys : List.of());
				}
			}
			return null;
		});
	}

	/**
	 * @param mutations local mutations whose reference keys are being compared
	 * @return internal primary keys in encounter order
	 */
	@Nonnull
	private static List<Integer> internalKeys(@Nonnull List<? extends LocalMutation<?, ?>> mutations) {
		return mutations.stream()
			.filter(ReferenceMutation.class::isInstance)
			.map(it -> ((ReferenceMutation<?>) it).getReferenceKey().internalPrimaryKey())
			.toList();
	}

	/**
	 * Checks both the replacement and the subsequent delete in fresh read sessions.
	 *
	 * @param scenario the replacement and its fixture
	 * @param state catalog mode during the replacement and deletion
	 * @param removalFirst whether to put each removal before its replacement
	 * @param snapshots observations before and after deletion
	 */
	private void run(
		@Nonnull Scenario scenario, @Nonnull CatalogState state, boolean removalFirst,
		@Nonnull List<Snapshot> snapshots
	) {
		withEvita(evita -> {
			prepare(evita, scenario, state);
			final String order = removalFirst ? "removal first" : "insert first";
			assertDoesNotThrow(() -> replace(evita, scenario, removalFirst), order);
			assertAll(order,
				() -> snapshots.add(read(evita, scenario, true)),
				() -> {
					deleteOwner(evita);
					snapshots.add(read(evita, scenario, false));
				}
			);
		});
	}

	/**
	 * Runs the work against a database of its own, whose test folder is removed afterwards.
	 *
	 * @param work the work to run while the database is open
	 */
	private void withEvita(@Nonnull Consumer<Evita> work) {
		final TestPaths paths = createTestPaths("ReferenceRowReplacementIndexingTest");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			work.accept(evita);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Deletes the owner of the replaced rows and asserts that it existed.
	 *
	 * @param evita the database holding the owner
	 */
	private static void deleteOwner(@Nonnull Evita evita) {
		final boolean deleted = evita.updateCatalog(TEST_CATALOG, session -> {
			return session.deleteEntity(PRODUCT, 1);
		});
		assertTrue(deleted);
	}

	/**
	 * @param evita the fixture database
	 * @param scenario schema and rows requested by the scenario
	 * @param state catalog mode to use after preparing the fixture
	 */
	private static void prepare(@Nonnull Evita evita, @Nonnull Scenario scenario, @Nonnull CatalogState state) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			seed(session, scenario);
		});
		if (state == CatalogState.ALIVE) {
			evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		}
	}

	/**
	 * @param session the fixture's write session
	 * @param scenario schema and rows requested by the scenario
	 */
	private static void seed(@Nonnull EvitaSessionContract session, @Nonnull Scenario scenario) {
		final String targetType = scenario.selfReflected() ? PRODUCT : PARAMETER;
		session.defineEntitySchema(targetType).updateVia(session);
		session.defineEntitySchema(GROUP).updateVia(session);
		session.defineEntitySchema(PRODUCT)
			.withReferenceToEntity(PARAMETERS, targetType, Cardinality.ZERO_OR_MORE, ref -> {
				ref.indexedForFilteringAndPartitioning()
					.indexedWithComponents(
						ReferenceIndexedComponents.REFERENCED_ENTITY,
						ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
					)
					.faceted()
					.withGroupTypeRelatedToEntity(GROUP);
				if (scenario == Scenario.ARCHIVE) {
					ref.indexedForFilteringAndPartitioningInScope(Scope.LIVE, Scope.ARCHIVED)
						.indexedWithComponentsInScope(
							Scope.ARCHIVED,
							ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY
						)
						.facetedInScope(Scope.LIVE, Scope.ARCHIVED);
				}
				ref.withAttribute(CODE, String.class, attr -> {
					attr.nullable();
					if (scenario == Scenario.ARCHIVE) {
						attr.filterableInScope(Scope.LIVE, Scope.ARCHIVED);
					} else {
						attr.filterable();
					}
					if (scenario == Scenario.SELF_REFLECTED_BATCH) {
						attr.sortable();
					}
				});
			}).updateVia(session);
		if (scenario.reflected()) {
			session.defineEntitySchema(targetType).withReflectedReferenceToEntity(MIRROR, PRODUCT, PARAMETERS, ref ->
				ref.withAttributesInherited().indexedForFiltering()
			).updateVia(session);
		}
		for (final int target : new int[]{1, 2}) {
			session.createNewEntity(targetType, target).upsertVia(session);
		}
		for (final int group : new int[]{3, 4}) {
			session.createNewEntity(GROUP, group).upsertVia(session);
		}
		final EntityBuilder owner = session.getEntity(PRODUCT, 1, referenceContentAllWithAttributes())
			.map(SealedEntity::openForWrite)
			.orElseGet(() -> session.createNewEntity(PRODUCT, 1))
			.setReference(PARAMETERS, 1, ref -> {
				if (scenario != Scenario.SELF_REFLECTED_BATCH) {
					ref.setGroup(GROUP, 3);
				}
				ref.setAttribute(CODE, "A");
			});
		if (scenario == Scenario.TWO_TARGETS) {
			owner.setReference(PARAMETERS, 2, ref -> ref.setGroup(GROUP, 4).setAttribute(CODE, "B"));
		}
		owner.upsertVia(session);
		if (scenario.shared) {
			session.createNewEntity(PRODUCT, 2)
				.setReference(PARAMETERS, 1, ref -> ref.setGroup(GROUP, 3).setAttribute(CODE, "A"))
				.upsertVia(session);
		}
	}

	/**
	 * @param evita database holding the seeded rows
	 * @param scenario replacement to submit
	 * @param removalFirst whether to put each removal before its replacement
	 * @return the mutations in submitted order
	 */
	@Nonnull
	private static List<LocalMutation<?, ?>> replace(
		@Nonnull Evita evita, @Nonnull Scenario scenario, boolean removalFirst
	) {
		return evita.updateCatalog(TEST_CATALOG, session -> {
			final EntityBuilder owner = session.getEntity(PRODUCT, 1, referenceContentAllWithAttributes())
				.orElseThrow().openForWrite();
			final List<LocalMutation<?, ?>> edits = new ArrayList<>();
			if (scenario == Scenario.REFLECTED) {
				addRow(edits, new ReferenceKey(PARAMETERS, 2, -2), 4, "D");
			}
			final ReferenceKey old = owner.getReferences(PARAMETERS, 1).iterator().next().getReferenceKey();
			final RemoveReferenceMutation remove = new RemoveReferenceMutation(old);
			if (removalFirst) {
				if (scenario == Scenario.EDIT_OLD) {
					edits.add(code(old, "B"));
				}
				edits.add(remove);
			}
			if (scenario == Scenario.SELF_REFLECTED_BATCH) {
				edits.add(new InsertReferenceMutation(new ReferenceKey(PARAMETERS, 2, -2)));
			}
			final ReferenceKey replacement = new ReferenceKey(PARAMETERS, 1, -1);
			if (scenario == Scenario.ARCHIVE) {
				edits.add(new InsertReferenceMutation(replacement));
				edits.add(new SetEntityScopeMutation(Scope.ARCHIVED));
			} else if (scenario == Scenario.EDIT_NEW_TWICE) {
				addRow(edits, replacement, scenario.group, "A");
				edits.add(code(replacement, "C"));
			} else if (scenario == Scenario.SELF_REFLECTED_BATCH) {
				edits.add(new InsertReferenceMutation(replacement));
				edits.add(code(replacement, "C"));
			} else {
				addRow(edits, replacement, scenario.group, "C");
			}
			if (scenario == Scenario.TWO_TARGETS) {
				final ReferenceKey oldSecond = owner.getReferences(PARAMETERS, 2).iterator().next().getReferenceKey();
				final RemoveReferenceMutation removeSecond = new RemoveReferenceMutation(oldSecond);
				if (removalFirst) {
					edits.add(removeSecond);
				}
				addRow(edits, new ReferenceKey(PARAMETERS, 2, -2), 4, "D");
				if (!removalFirst) {
					edits.add(removeSecond);
				}
			}
			if (!removalFirst) {
				if (scenario == Scenario.EDIT_OLD) {
					edits.add(code(old, "B"));
				}
				edits.add(remove);
			}
			session.upsertEntity(new EntityUpsertMutation(
				PRODUCT, 1, EntityExistence.MUST_EXIST, edits.toArray(LocalMutation<?, ?>[]::new)
			));
			return edits;
		});
	}

	/**
	 * @param edits list to append to
	 * @param key exact key of the inserted row
	 * @param group group of the new row
	 * @param value code of the new row
	 */
	private static void addRow(
		@Nonnull List<LocalMutation<?, ?>> edits, @Nonnull ReferenceKey key, int group, @Nonnull String value
	) {
		edits.add(new InsertReferenceMutation(key));
		edits.add(new SetReferenceGroupMutation(key, GROUP, group));
		edits.add(code(key, value));
	}

	/**
	 * @param key exact key of the edited row
	 * @param value new code for the row
	 * @return the attribute edit
	 */
	@Nonnull
	private static ReferenceAttributeMutation code(@Nonnull ReferenceKey key, @Nonnull String value) {
		return new ReferenceAttributeMutation(key, new UpsertAttributeMutation(CODE, value));
	}

	/**
	 * @param evita the database to query after the write session closes
	 * @param scenario fixture defining the expected rows
	 * @param ownerPresent whether the replacement owner still exists
	 * @return stored rows and queried primary keys
	 */
	@Nonnull
	private static Snapshot read(@Nonnull Evita evita, @Nonnull Scenario scenario, boolean ownerPresent) {
		final Scope scope = scenario == Scenario.ARCHIVE ? Scope.ARCHIVED : Scope.LIVE;
		final List<Row> expected = new ArrayList<>();
		if (ownerPresent) {
			if (scenario == Scenario.SELF_REFLECTED_BATCH) {
				expected.add(new Row(1, 1, null, "C"));
				expected.add(new Row(1, 2, null, null));
			} else {
				expected.add(scenario == Scenario.ARCHIVE ?
					new Row(1, 1, null, null) : new Row(1, 1, scenario.group, "C"));
			}
			if (scenario == Scenario.TWO_TARGETS || scenario == Scenario.REFLECTED) {
				expected.add(new Row(1, 2, 4, "D"));
			}
		}
		if (scenario.shared) {
			expected.add(new Row(2, 1, 3, "A"));
		}
		return evita.queryCatalog(TEST_CATALOG, session -> {
			final List<StoredRow> primary = rows(session, PRODUCT, PARAMETERS, scope);
			final List<List<Integer>> queries = new ArrayList<>();
			final List<Executable> checks = new ArrayList<>();
			checks.add(() -> assertEquals(expected, primary.stream().map(StoredRow::row).toList()));
			for (final int target : new int[]{1, 2}) {
				final FilterConstraint byTarget = entityPrimaryKeyInSet(target);
				final List<Integer> matching = owners(expected, row -> row.target() == target);
				final long groupCount = expected.stream().filter(row -> row.target() == target)
					.map(Row::group).distinct().count();
				// facetHaving combines the groups a target is filed under with AND, and each owner files the target
				// under one group only, so a target filed under two groups matches no owner
				checks.add(() -> check(
					session, PRODUCT, scope, userFilter(facetHaving(PARAMETERS, byTarget)),
					groupCount > 1 ? List.of() : matching, queries
				));
				checks.add(() -> check(
					session, PRODUCT, scope,
					referenceHaving(PARAMETERS, entityHaving(scope(Scope.LIVE), byTarget)), matching, queries
				));
			}
			for (final int group : new int[]{3, 4}) {
				checks.add(() -> check(
					session, PRODUCT, scope,
					referenceHaving(PARAMETERS, groupHaving(scope(Scope.LIVE), entityPrimaryKeyInSet(group))),
					owners(expected, row -> Objects.equals(group, row.group())), queries
				));
			}
			for (final String code : List.of("A", "B", "C", "D")) {
				checks.add(() -> check(
					session, PRODUCT, scope, referenceHaving(PARAMETERS, attributeEquals(CODE, code)),
					owners(expected, row -> code.equals(row.code())), queries
				));
			}

			final List<StoredRow> mirror;
			if (scenario.reflected()) {
				final String targetType = scenario.selfReflected() ? PRODUCT : PARAMETER;
				mirror = rows(session, targetType, MIRROR, scope);
				final List<Row> expectedMirror = expected.stream()
					.map(row -> new Row(row.target(), row.owner(), null, row.code()))
					.toList();
				checks.add(() -> assertEquals(expectedMirror, mirror.stream().map(StoredRow::row).toList()));
				if (ownerPresent && scenario == Scenario.SELF_REFLECTED_BATCH) {
					checks.add(() -> assertEquals(
						primary.getFirst().internalKey(), mirror.getFirst().internalKey(), "self reference key"
					));
				}
				checks.add(() -> check(
					session, targetType, scope, referenceHaving(MIRROR, entityHaving(entityPrimaryKeyInSet(1))),
					owners(expectedMirror, row -> row.target() == 1), queries
				));
				for (final String code : List.of("A", "C", "D")) {
					checks.add(() -> check(
						session, targetType, scope, referenceHaving(MIRROR, attributeEquals(CODE, code)),
						owners(expectedMirror, row -> code.equals(row.code())), queries
					));
				}
			} else {
				mirror = List.of();
			}
			assertAll(ownerPresent ? "after replacement" : "after deletion", checks);
			return new Snapshot(primary, mirror, queries);
		});
	}

	/**
	 * @param session the read session
	 * @param type type of the entities owning the rows
	 * @param reference name of the reference to fetch
	 * @param scope scope in which to load the owners
	 * @return stored rows including their exact internal keys
	 */
	@Nonnull
	private static List<StoredRow> rows(
		@Nonnull EvitaSessionContract session, @Nonnull String type, @Nonnull String reference, @Nonnull Scope scope
	) {
		return Stream.of(1, 2)
			.flatMap(pk -> session.getEntity(type, pk, new Scope[]{scope}, referenceContentAllWithAttributes())
				.stream())
			.filter(entity -> entity.getScope() == scope)
			.flatMap(entity -> entity.getReferences(reference).stream()
				.map(ref -> new StoredRow(
					new Row(
						entity.getPrimaryKey(), ref.getReferencedPrimaryKey(),
						ref.getGroup().map(EntityReferenceContract::getPrimaryKey).orElse(null),
						ref.getAttribute(CODE)
					),
					ref.getReferenceKey().internalPrimaryKey()
				)))
			.sorted(Comparator.comparingInt((StoredRow stored) -> stored.row().owner())
				.thenComparingInt(stored -> stored.row().target()))
			.toList();
	}

	/**
	 * @param expected fixture rows with explicit owner keys
	 * @param matches predicate used to select the expected owners
	 * @return sorted primary keys for matching fixture rows
	 */
	@Nonnull
	private static List<Integer> owners(@Nonnull List<Row> expected, @Nonnull Predicate<Row> matches) {
		return expected.stream().filter(matches).map(Row::owner).distinct().sorted().toList();
	}

	/**
	 * Checks a query and records its result for the comparison across submission orders.
	 *
	 * @param session the read session
	 * @param collection type of entity being queried
	 * @param scope scope of the query
	 * @param constraint the indexed filter to exercise
	 * @param expected primary keys independently specified by the fixture
	 * @param queries results to compare across submission orders
	 */
	private static void check(
		@Nonnull EvitaSessionContract session, @Nonnull String collection, @Nonnull Scope scope,
		@Nonnull FilterConstraint constraint, @Nonnull List<Integer> expected, @Nonnull List<List<Integer>> queries
	) {
		queries.add(check(session, collection, scope, constraint, expected));
	}

	/**
	 * Asserts the primary keys a query returns.
	 *
	 * @param session the read session
	 * @param collection type of entity being queried
	 * @param scope scope of the query
	 * @param constraint the indexed filter to exercise
	 * @param expected primary keys independently specified by the fixture
	 * @return the primary keys the query returned, in ascending order
	 */
	@Nonnull
	private static List<Integer> check(
		@Nonnull EvitaSessionContract session, @Nonnull String collection, @Nonnull Scope scope,
		@Nonnull FilterConstraint constraint, @Nonnull List<Integer> expected
	) {
		final List<Integer> keys = session.queryListOfEntityReferences(
			query(collection(collection), filterBy(scope(scope), constraint), orderBy(entityPrimaryKeyNatural(ASC)))
		).stream().map(EntityReferenceContract::getPrimaryKey).toList();
		assertEquals(expected, keys, constraint.toString());
		return keys;
	}

	/**
	 * Rows and query results observed in a single read session.
	 */
	private record Snapshot(
		@Nonnull List<StoredRow> primary, @Nonnull List<StoredRow> mirror, @Nonnull List<List<Integer>> queries
	) {}

	/**
	 * A row with the internal key persisted for it.
	 */
	private record StoredRow(@Nonnull Row row, int internalKey) {}

	/**
	 * Owner and target keys with the row's group and code.
	 */
	private record Row(int owner, int target, @Nullable Integer group, @Nullable String code) {}

	/**
	 * Writes over references indexed only by their referenced entity.
	 */
	private enum EntityComponentWrite {
		TRANSFER_UNIQUE_VALUE,
		DELTA,
		TRANSIENT_THIRD_ROW,
		/**
		 * Inserts, edits and removes a second row of the target after archiving the owner, all in one write. Nothing
		 * may move: ahead of the scope change, the row would take a unique value another live owner holds.
		 */
		TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER;

		/**
		 * Lists the submission orders the write is built in. Every write is submitted with the new row's insert first.
		 * DELTA is built insert-first only: with the removal first, its fixture submits no insert of the replacement
		 * row, so the batch would edit a row that was never inserted. TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER removes
		 * no stored row, so it has no removal-first form.
		 *
		 * @return one entry per submission order: whether the old row's removal precedes the new row's insert
		 */
		@Nonnull
		boolean[] removalFirstOrders() {
			return this == DELTA || this == TRANSIENT_ROW_AFTER_ARCHIVE_KEEPS_ORDER ?
				new boolean[]{false} : new boolean[]{true, false};
		}
	}

	/**
	 * Replacement variants and the group and owner configuration they use.
	 */
	private enum Scenario {
		SAME_GROUP(3, false),
		SAME_GROUP_SHARED(3, true),
		OTHER_GROUP(4, false),
		OTHER_GROUP_SHARED(4, true),
		EDIT_NEW_TWICE(3, true),
		EDIT_OLD(3, true),
		REFLECTED(3, false),
		SELF_REFLECTED(3, false),
		SELF_REFLECTED_BATCH(3, false),
		ARCHIVE(3, false),
		TWO_TARGETS(3, false);

		private final int group;
		private final boolean shared;

		/**
		 * @param group group of the replacement row
		 * @param shared whether another owner also references target 1
		 */
		Scenario(int group, boolean shared) {
			this.group = group;
			this.shared = shared;
		}

		/**
		 * @return whether the schema defines a reflected counterpart
		 */
		boolean reflected() {
			return this == REFLECTED || selfReflected();
		}

		/**
		 * @return whether the primary and reflected references both point to the product collection
		 */
		boolean selfReflected() {
			return this == SELF_REFLECTED || this == SELF_REFLECTED_BATCH;
		}
	}
}
