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

package io.evitadb.api.functional.fulltext;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;

import javax.annotation.Nonnull;
import java.util.Locale;

import static io.evitadb.api.query.QueryConstraints.entityFetchAll;
import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static java.math.BigDecimal.valueOf;

/** Shared fulltext datasets for place weights, composition and ranking parity. */
final class FulltextRankingFixtures {
	/** Primary keys of the live `Item` entities the ranking explanation data defines; shared, so never modified. */
	static final int[] LIVE_KEYS = {1, 2, 3, 4, 5, 6, 7};

	/** Fixture definitions are used through their static entry points. */
	private FulltextRankingFixtures() {
	}

	/**
	 * Defines the scoped, reference and split-text data shared by ranking and explanation tests.
	 *
	 * @param evita engine holding the dataset
	 * @param catalog name of the test catalog to populate
	 */
	static void defineRankingExplanation(@Nonnull Evita evita, @Nonnull String catalog) {
		evita.updateCatalog(catalog, session -> {
			session.getCatalogSchema().openForWrite()
				.withFulltextLanguage("en", language -> language.wordNumberSplit()).updateVia(session);
			session.defineEntitySchema("SplitText").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, attribute -> attribute.localized().searchable())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("SplitText", 1)
				.setAttribute("text", Locale.ENGLISH, "amber1234"));
			session.upsertEntity(session.createNewEntity("SplitText", 2)
				.setAttribute("text", Locale.ENGLISH, "amber 1234"));
			session.upsertEntity(session.createNewEntity("SplitText", 3)
				.setAttribute("text", Locale.ENGLISH, "plain"));
			definePlaceWeights(session, new String[]{"Item"}, LIVE_KEYS);
			definePlaceIdentity(session);
			session.upsertEntity(session.getEntity("Item", 4, entityFetchAll().getRequirements())
				.orElseThrow().openForWrite()
				.setReference("r", 104, row -> row.setAttribute("text", Locale.ENGLISH, "quartz cobalt")));
			session.upsertEntity(session.createNewEntity("Item", 8).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, "quartz"));
			session.getEntitySchemaOrThrowException("Item").openForWrite()
				.withReferenceToEntity("grouped", "ItemBlock", Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.withGroupTypeRelatedToEntity("ItemBlock"))
				.updateVia(session);
			session.upsertEntity(session.getEntity("Item", 1, entityFetchAll().getRequirements())
				.orElseThrow().openForWrite()
				.setAssociatedData("text", Locale.ENGLISH, "quartz")
				.setReference("grouped", 106, row -> row.setGroup("ItemBlock", 104)));
			session.upsertEntity(session.createNewEntity("PlaceTarget", 5).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, new String[]{"violetberry violetberry violetberry"}));
			session.upsertEntity(session.createNewEntity("PlaceOwner", 4)
				.setAttribute("text", Locale.ENGLISH, new String[]{"unrelated"})
				.setReference("blocks", 1).setReference("blocks", 5));
			session.upsertEntity(session.createNewEntity("PlaceOwner", 5).setScope(Scope.ARCHIVED)
				.setAttribute("text", Locale.ENGLISH, new String[]{"unrelated"}));
		});
	}

	/**
	 * Defines equivalent collections with different schema weights and a mix of searchable place kinds.
	 *
	 * @param session the active fixture session
	 * @param types the owner types whose place weights should be defined
	 * @param ownerKeys owner primary keys written to each populated type
	 */
	static void definePlaceWeights(
		@Nonnull EvitaSessionContract session, @Nonnull String[] types, @Nonnull int[] ownerKeys
	) {
		for (int kind = 0; kind < types.length; kind++) {
			final int placeKind = kind;
			final String target = types[kind] + "Block";
			session.defineEntitySchema(target).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, a -> a.localized().nullable()
					.searchableInScope(Scope.values()).lengthPivot(25)
					.searchWeight(placeKind == 4 ? valueOf(6) : valueOf(2)))
				.withAttribute("hidden", String.class, a -> a.localized().nullable())
				.withAttribute("liveOnly", String.class, a -> a.localized().nullable().searchable())
				.withAssociatedData("text", String.class, a -> a.localized().nullable()
					.searchableInScope(Scope.values()).lengthPivot(25)
					.searchWeight(placeKind == 5 ? valueOf(6) : valueOf(2)))
				.withAssociatedData("hidden", String.class, a -> a.localized().nullable())
				.withAssociatedData("liveOnly", String.class, a -> a.localized().nullable().searchable())
				.withReferenceToEntity("child", target, Cardinality.ZERO_OR_MORE, r -> r.indexedForFiltering())
				.withReferenceTo("tags", "Tag", Cardinality.ZERO_OR_MORE,
					r -> r.indexedForFilteringInScope(Scope.values())
					.withAttribute("text", String.class, a -> a.localized().nullable()
						.searchableInScope(Scope.values()).lengthPivot(25).searchWeight(valueOf(4))))
				.updateVia(session);
			for (int id = 104; id <= 107; id++) {
				final EntityBuilder block = session.createNewEntity(target, id)
					.setAttribute("text", Locale.ENGLISH, id == 104 ? "quartz" : "plain")
					.setAssociatedData("text", Locale.ENGLISH, id == 105 ? "quartz" : "plain");
				if (id == 104) block.setAttribute("liveOnly", Locale.ENGLISH, "zircon")
					.setAssociatedData("liveOnly", Locale.ENGLISH, "jasper");
				if (id == 107) block.setReference("tags", 1,
					r -> r.setAttribute("text", Locale.ENGLISH, "quartz")).setReference("child", 104);
				session.upsertEntity(block);
			}
		}
		for (int kind = 0; kind <= types.length; kind++) {
			final int placeKind = kind;
			final String type = kind == types.length ? "Empty" : types[kind];
			final String target = kind == types.length ? "ItemBlock" : type + "Block";
			session.defineEntitySchema(type).withoutGeneratedPrimaryKey().withHierarchy().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, a -> a.localized().nullable()
					.searchableInScope(Scope.values()).lengthPivot(25)
					.searchWeight(placeKind == 1 ? valueOf(3) : valueOf(1)))
				.withAttribute("other", String.class, a -> a.localized().nullable().searchable())
				.withAttribute("scopeCounter", String[].class,
					a -> a.localized().nullable().searchableInScope(Scope.values()))
				.withAttribute("hidden", String.class, a -> a.localized().nullable())
				.withAttribute("liveOnly", String.class, a -> a.localized().nullable().searchable())
				.withAssociatedData("text", String.class, a -> a.localized().nullable()
					.searchableInScope(Scope.values()).lengthPivot(25)
					.searchWeight(placeKind == 2 ? valueOf(3) : valueOf(1)))
				.withAssociatedData("hidden", String.class, a -> a.localized().nullable())
				.withAssociatedData("liveOnly", String.class, a -> a.localized().nullable().searchable())
				.withReferenceToEntity("r", target, Cardinality.ZERO_OR_MORE,
					r -> r.indexedForFilteringInScope(Scope.values())
					.searchableThroughInScope(COMPOSITION, valueOf(0.5), Scope.values())
					.withAttribute("text", String.class, a -> a.localized().nullable()
					.searchableInScope(Scope.values()).lengthPivot(25)
						.searchWeight(placeKind == 3 ? valueOf(3) : valueOf(1)))
					.withAttribute("hidden", String.class, a -> a.localized().nullable())
					.withAttribute("liveOnly", String.class, a -> a.localized().nullable().searchable()))
				.withReferenceToEntity("s", "ItemBlock", Cardinality.ZERO_OR_MORE,
					r -> r.indexedForFilteringInScope(Scope.values())
						.searchableThroughInScope(COMPOSITION, valueOf(0.5), Scope.values()))
				.withReferenceToEntity("raw", target, Cardinality.ZERO_OR_MORE, r -> r.indexedForFiltering())
				.withReferenceToEntity("live", target, Cardinality.ZERO_OR_MORE,
					r -> r.indexedForFiltering().searchableThrough(COMPOSITION))
				.updateVia(session);
			if (type.equals("Empty")) continue;
			for (final int id : ownerKeys) {
				final EntityBuilder owner = session.createNewEntity(type, id)
					.setAttribute("text", Locale.ENGLISH, id == 1 ? "quartz" : "plain")
					.setAssociatedData("text", Locale.ENGLISH, id == 2 ? "quartz" : "plain");
				if (id == 1) owner.setAttribute("scopeCounter", Locale.ENGLISH,
					new String[]{"cobalt", "ochre", "opal"});
				if (id == 2) owner.setAttribute("liveOnly", Locale.ENGLISH, "cobalt")
					.setAssociatedData("liveOnly", Locale.ENGLISH, "ochre")
					.setReference("r", 106, r -> r.setAttribute("liveOnly", Locale.ENGLISH, "opal"));
				if (id == 6) owner.setAttribute("scopeCounter", Locale.ENGLISH, new String[]{"zircon", "jasper"});
				if (id == 3) owner.setReference("r", 106,
					r -> r.setAttribute("text", Locale.ENGLISH, "quartz"));
				if (id == 4 || id == 5 || id == 7) owner.setReference("r", 100 + id);
				if (id == 6) owner.setReference("s", 104);
				session.upsertEntity(owner);
			}
		}
		session.defineEntitySchema("Scopes").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
			.withAttribute("text", String.class, a -> a.localized().nullable().searchableInScope(Scope.values()))
			.withAssociatedData("text", String.class,
				a -> a.localized().nullable().searchableInScope(Scope.values()))
			.updateVia(session);
		for (int id = 1; id <= 4; id++) {
			final EntityBuilder entity = session.createNewEntity("Scopes", id);
			if (id % 2 == 1) entity.setAttribute("text", Locale.ENGLISH, "quartz");
			else entity.setAssociatedData("text", Locale.ENGLISH, "quartz");
			session.upsertEntity(entity);
			if (id >= 3) session.archiveEntity("Scopes", id);
		}
		session.defineEntitySchema("Predicate").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
			.withReferenceTo("r", "Tag", Cardinality.ZERO_OR_MORE, r -> r.indexedForFiltering()
				.withAttribute("a", String.class, a -> a.localized().nullable().searchable())
				.withAttribute("b", String.class, a -> a.localized().nullable().searchable()))
			.updateVia(session);
		for (int id = 1; id <= 3; id++) {
			final int key = id;
			session.upsertEntity(session.createNewEntity("Predicate", id).setReference("r", 100 + id,
				r -> r.setAttribute("a", Locale.ENGLISH, key == 2 ? "plain" : "quartz")
					.setAttribute("b", Locale.ENGLISH, key == 1 ? "plain" : "quartz")));
		}
		session.defineEntitySchema("FacetTree").withoutGeneratedPrimaryKey().withHierarchy()
			.withLocale(Locale.ENGLISH)
			.withAttribute("targetOnly", String.class, a -> a.localized().nullable().searchable())
			.withAssociatedData("text", String.class, a -> a.localized().nullable().searchable())
			.updateVia(session);
		for (final String type : new String[]{"FacetOwner", "EmptyFacetOwner"}) {
			session.defineEntitySchema(type).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("text", String.class, a -> a.localized().nullable().searchable())
				.withAssociatedData("text", String.class, a -> a.localized().nullable().searchable())
				.withReferenceToEntity("r", "FacetTree", Cardinality.ZERO_OR_MORE,
					r -> r.indexedForFiltering().faceted()).updateVia(session);
		}
		session.upsertEntity(session.createNewEntity("FacetTree", 104)
			.setAttribute("targetOnly", Locale.ENGLISH, "quartz")
			.setAssociatedData("text", Locale.ENGLISH, "quartz"));
		session.upsertEntity(session.createNewEntity("FacetTree", 105).setParent(104)
			.setAttribute("targetOnly", Locale.ENGLISH, "quartz")
			.setAssociatedData("text", Locale.ENGLISH, "quartz"));
		session.upsertEntity(session.createNewEntity("FacetOwner", 1).setReference("r", 104)
			.setAttribute("text", Locale.ENGLISH, "quartz"));
		session.upsertEntity(session.createNewEntity("FacetOwner", 2).setReference("r", 105)
			.setAssociatedData("text", Locale.ENGLISH, "quartz"));
		// A self-reference must use schema defaults for its target even when the owner's own place is overridden.
		session.defineEntitySchema("Self").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
			.withAttribute("text", String.class, a -> a.localized().nullable().searchable())
			.withReferenceToEntity("r", "Self", Cardinality.ZERO_OR_MORE,
				r -> r.indexedForFilteringInScope(Scope.values())
						.searchableThroughInScope(COMPOSITION, valueOf(0.5), Scope.values())).updateVia(session);
		session.upsertEntity(session.createNewEntity("Self", 1).setAttribute("text", Locale.ENGLISH, "quartz"));
		session.upsertEntity(session.createNewEntity("Self", 2)
			.setAttribute("text", Locale.ENGLISH, "plain").setReference("r", 1));
	}

	/**
	 * Creates colliding own and target place ids and different target ids across scopes.
	 *
	 * @param session the active fixture session
	 */
	static void definePlaceIdentity(@Nonnull EvitaSessionContract session) {
		final Scope[] scopes = {Scope.LIVE, Scope.ARCHIVED};
		session.defineEntitySchema("PlaceTarget").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
			.withAttribute("filler", String.class, a -> a.localized().nullable().searchableInScope(Scope.ARCHIVED))
			.withAttribute("text", String[].class,
				a -> a.localized().nullable().searchableInScope(scopes).lengthPivot(100))
			.updateVia(session);
		session.defineEntitySchema("PlaceOwner").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
			.withAttribute("text", String[].class, a -> a.localized().searchableInScope(scopes).lengthPivot(100))
			.withReferenceToEntity("blocks", "PlaceTarget", Cardinality.ZERO_OR_MORE,
				r -> r.indexedForFilteringInScope(scopes).searchableThroughInScope(COMPOSITION, valueOf(1), scopes))
			.updateVia(session);
		session.upsertEntity(session.createNewEntity("PlaceTarget", 4).setScope(Scope.ARCHIVED)
			.setAttribute("filler", Locale.ENGLISH, "unrelated"));
		session.upsertEntity(session.createNewEntity("PlaceTarget", 1)
			.setAttribute("text", Locale.ENGLISH, new String[]{"violet"}));
		session.upsertEntity(session.createNewEntity("PlaceTarget", 2)
			.setAttribute("text", Locale.ENGLISH, new String[]{"silver", "violet"}));
		session.upsertEntity(session.createNewEntity("PlaceTarget", 3).setScope(Scope.ARCHIVED)
			.setAttribute("text", Locale.ENGLISH, new String[]{"silver"}));
		for (int id = 1; id <= 3; id++) {
			final EntityBuilder owner = session.createNewEntity("PlaceOwner", id)
				.setAttribute("text", Locale.ENGLISH, new String[]{id == 1 ? "silver" : "unrelated"})
				.setReference("blocks", id == 2 ? 2 : 1);
			if (id == 3) {
				owner.setReference("blocks", 3);
			}
			session.upsertEntity(owner);
		}
	}

}
