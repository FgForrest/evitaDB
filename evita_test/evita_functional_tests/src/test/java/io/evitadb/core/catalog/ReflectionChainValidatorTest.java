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

package io.evitadb.core.catalog;

import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.ReflectionChainValidator.ReflectionChains;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

/** Exercises validation against two schema and collection-membership views. */
@DisplayName("Reflection chain validation across collection identity changes")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectionChainValidatorTest implements EvitaTestSupport {

	/** The temporary directories used by the fixture catalog. */
	private TestPaths paths;
	/** The engine that supplies collections with distinct primary keys. */
	private Evita evita;
	/** The catalog that owns the collections used in the two views. */
	private Catalog catalog;

	/** Creates real collections while keeping the legacy schema declarations in the test views. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths(getClass().getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			for (final String name : List.of("A", "S", "B", "T", "C")) {
				session.defineEntitySchema(name).updateVia(session);
			}
		});
		this.catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
	}

	/** Closes the engine and removes its temporary files. */
	@AfterEach
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/** A surviving collection taking a vacated name must earn its own chain allowance. */
	@Test
	@DisplayName("Refuses a chain on a survivor renamed to the name of a removed collection")
	void shouldRefuseChainWhenSurvivorTakesRemovedCollectionsName() {
		final ReflectionChains previous = collect(
			Map.of("A", collection("A"), "S", collection("S"), "B", collection("B")),
			chainOwner("A", "S", "x"), chainSource("S", "A"), EntitySchema._internalBuild("B")
		);
		final ReflectionChains current = collect(
			Map.of("A", collection("B"), "T", collection("S")),
			chainOwner("A", "T", "x"), chainSource("T", "A")
		);

		final InvalidSchemaMutationException refusal = assertThrowsExactly(
			InvalidSchemaMutationException.class, () -> ReflectionChainValidator.refuseNewChains(current, previous)
		);
		assertEquals(
			"Reflected reference `A.x` cannot reflect `T.mid`, which itself reflects `A.base`.", refusal.getMessage()
		);
	}

	/** The removed owner's outer reference must not add to the surviving owner's allowance. */
	@Test
	@DisplayName("Refuses the added outer reflection when two previous chain names would coincide")
	void shouldRefuseAddedOuterReferenceWhenPreviousChainNamesCollide() {
		final ReflectionChains previous = collect(
			Map.of("A", collection("A"), "S", collection("S"), "B", collection("B"), "T", collection("T")),
			chainOwner("A", "S", "x"), chainSource("S", "A"),
			chainOwner("B", "T", "y"), chainSource("T", "B")
		);
		final EntitySchema owner = chainOwner("B", "T", "x");
		// EntitySchema indexes one reflection per source. Expose both declarations at the validator boundary.
		final EntitySchemaContract ownerWithBoth = new EntitySchemaDecorator(this.catalog::getSchema, owner) {
			/** Returns the original reference and both outer reflection declarations for this view. */
			@Nonnull
			@Override
			public Map<String, ReferenceSchemaContract> getReferences() {
				return Map.of(
					"base", owner.getReferenceOrThrowException("base"),
					"x", owner.getReferenceOrThrowException("x"),
					"y", ReflectedReferenceSchema._internalBuild("y", "T", "mid",
						null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT)
				);
			}
		};
		final ReflectionChains current = collect(
			Map.of("B", collection("A"), "T", collection("S")),
			ownerWithBoth, chainSource("T", "B")
		);

		final InvalidSchemaMutationException refusal = assertThrowsExactly(
			InvalidSchemaMutationException.class, () -> ReflectionChainValidator.refuseNewChains(current, previous)
		);
		assertEquals(
			"Reflected reference `B.y` cannot reflect `T.mid`, which itself reflects `B.base`.", refusal.getMessage()
		);
	}

	/** A fresh primary key can inherit the chain allowance at the recreated collection's name. */
	@Test
	@DisplayName("Allows the existing chain when a collection is removed and recreated under the same name")
	void shouldAllowChainWhenCollectionIsRecreatedUnderSameName() {
		final ReflectionChains previous = collectOriginalChain();
		final ReflectionChains current = collect(
			Map.of("A", collection("C"), "S", collection("S")),
			chainOwner("A", "S", "x"), chainSource("S", "A")
		);

		assertDoesNotThrow(() -> ReflectionChainValidator.refuseNewChains(current, previous));
	}

	/** The chain allowance follows a collection with an unchanged key to its new name. */
	@Test
	@DisplayName("Allows the existing chain when its owner is renamed")
	void shouldAllowChainWhenOwnerIsRenamed() {
		final ReflectionChains previous = collectOriginalChain();
		final ReflectionChains current = collect(
			Map.of("B", collection("A"), "S", collection("S")),
			chainOwner("B", "S", "x"), chainSource("S", "B")
		);

		assertDoesNotThrow(() -> ReflectionChainValidator.refuseNewChains(current, previous));
	}

	/** Each participant in a swap follows its own primary key once. */
	@Test
	@DisplayName("Allows the existing chain when its two participants swap names")
	void shouldAllowChainWhenParticipantsSwapNames() {
		final ReflectionChains previous = collectOriginalChain();
		final ReflectionChains current = collect(
			Map.of("S", collection("A"), "A", collection("S")),
			chainOwner("S", "A", "x"), chainSource("A", "S")
		);

		assertDoesNotThrow(() -> ReflectionChainValidator.refuseNewChains(current, previous));
	}

	/** A rename takes precedence when a fresh collection takes the survivor's previous name. */
	@Test
	@DisplayName("Allows the chain only at the new name when a new collection takes the old name")
	void shouldFollowRenamedOwnerWhenNewCollectionTakesItsOldName() {
		final ReflectionChains previous = collectOriginalChain();
		final Map<String, EntityCollection> collections =
			Map.of("B", collection("A"), "S", collection("S"), "A", collection("C"));
		final ReflectionChains renamed = collect(
			collections, chainOwner("B", "S", "x"), chainSource("S", "B"), EntitySchema._internalBuild("A")
		);
		final ReflectionChains atOldName = collect(
			collections, chainOwner("A", "S", "x"), chainSource("S", "A"), EntitySchema._internalBuild("B")
		);

		assertDoesNotThrow(() -> ReflectionChainValidator.refuseNewChains(renamed, previous));
		final InvalidSchemaMutationException refusal = assertThrowsExactly(
			InvalidSchemaMutationException.class, () -> ReflectionChainValidator.refuseNewChains(atOldName, previous)
		);
		assertEquals(
			"Reflected reference `A.x` cannot reflect `S.mid`, which itself reflects `A.base`.", refusal.getMessage()
		);
	}

	/** Collects the baseline chain shared by the acceptance controls. */
	@Nonnull
	private ReflectionChains collectOriginalChain() {
		return collect(
			Map.of("A", collection("A"), "S", collection("S")),
			chainOwner("A", "S", "x"), chainSource("S", "A")
		);
	}

	/** Returns a collection whose primary key identifies a participant in the supplied views. */
	@Nonnull
	private EntityCollection collection(@Nonnull String name) {
		return this.catalog.getCollectionForEntityOrThrowException(name);
	}

	/** Collects chains using the declarations and membership of one view. */
	@Nonnull
	private static ReflectionChains collect(
		@Nonnull Map<String, EntityCollection> collections,
		@Nonnull EntitySchemaContract... schemas
	) {
		final Map<String, EntitySchemaContract> schemasByName = CollectionUtils.createHashMap(schemas.length);
		for (final EntitySchemaContract schema : schemas) {
			schemasByName.put(schema.getName(), schema);
		}
		return ReflectionChainValidator.collect(schemasByName, collections::get);
	}

	/** Declares the outer reflection and the original reference in the same schema. */
	@Nonnull
	private static EntitySchema chainOwner(
		@Nonnull String name, @Nonnull String source, @Nonnull String outerReference
	) {
		return schema(name, Map.of(
			"base", ReferenceSchema._internalBuild(
				"base", source, true, Cardinality.ZERO_OR_MORE, null, false, null, null,
				null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
			),
			outerReference, ReflectedReferenceSchema._internalBuild(outerReference, source, "mid",
				null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT)
		));
	}

	/** Declares the chain's intermediate reflection pointing back to the original reference. */
	@Nonnull
	private static EntitySchema chainSource(@Nonnull String name, @Nonnull String original) {
		return schema(name, Map.of("mid", ReflectedReferenceSchema._internalBuild("mid", original, "base",
			null, ReflectedReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT)));
	}

	/** Builds a real entity schema with the supplied reference declarations. */
	@Nonnull
	private static EntitySchema schema(@Nonnull String name, @Nonnull Map<String, ReferenceSchemaContract> references) {
		return EntitySchema._internalBuild(
			1, name, null, null, null, true, false, null, false, null, 2,
			Set.of(), Set.of(), Map.of(), Map.of(), references, Set.of(), Map.of()
		);
	}
}
