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

package io.evitadb.core.query;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.CacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrenceDemand;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.evitadb.api.requestResponse.schema.ReferenceSearchMode.COMPOSITION;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;

/** Shares the searchable catalog and root planning setup for fulltext query tests. */
public final class QueryPlanningTestSupport {
	/** Entity type with searchable owner and reference text in both scopes. */
	public static final String OWNER = "Owner";
	/** Searchable referenced entity type. */
	public static final String TARGET = "Target";
	/** Searchable reference group entity type. */
	public static final String GROUP = "TargetGroup";
	/** Reference with scoped searchable row text and target indexes. */
	public static final String LABELS = "labels";
	/** Reference used by a single owner. */
	public static final String SINGLE_LABELS = "singleLabels";
	/** Partitioned reference that supports the reflected path. */
	public static final String LINKED = "linked";
	/** Entity type that searches through a composed reference. */
	public static final String COMPOSITION_OWNER = "CompositionOwner";
	/** Composition target with no searchable text. */
	private static final String TEXTLESS_TARGET = "TextlessTarget";

	/** Utility class with no instances. */
	private QueryPlanningTestSupport() {
	}

	/** Creates shared, single-owner and reflected partitions alongside scoped searchable fields. */
	public static void createDataSet(@Nonnull Evita evita, @Nonnull String catalogName) {
		evita.updateCatalog(catalogName, session -> {
			session.defineEntitySchema(TARGET).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("size", Integer.class, attr -> attr.filterable())
				.updateVia(session);
			session.defineEntitySchema(GROUP).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withAttribute("available", Boolean.class, attr -> attr.filterable())
				.updateVia(session);
			session.defineEntitySchema(TEXTLESS_TARGET).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.updateVia(session);
			session.defineEntitySchema(COMPOSITION_OWNER).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
				.withAttribute("name", String.class, attr -> attr.localized())
				.withReferenceToEntity("composed", TEXTLESS_TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().searchableThrough(COMPOSITION))
				.updateVia(session);
			session.defineEntitySchema(OWNER).withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH, Locale.FRENCH)
				.withAttribute("name", String.class, attr -> attr.localized().searchableInScope(LIVE, ARCHIVED))
				.withReferenceToEntity(LABELS, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringInScope(LIVE, ARCHIVED).faceted()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.indexedWithComponentsInScope(ARCHIVED, ReferenceIndexedComponents.REFERENCED_ENTITY,
							ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY)
						.withGroupTypeRelatedToEntity(GROUP)
						.bucketedInScope(LIVE, "size",
							ExpressionFactory.parse("$reference.referencedEntity?.attributes['size'] ?? 0"),
							ExpressionFactory.parse("$reference.groupEntity?.attributes['available'] == true"))
						.withAttribute("note", String.class,
							attr -> attr.localized().searchableInScope(LIVE, ARCHIVED)))
				.withReferenceToEntity(SINGLE_LABELS, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFiltering().indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY)
						.withAttribute("note", String.class, attr -> attr.localized().searchable()))
				.withReferenceToEntity(LINKED, TARGET, Cardinality.ZERO_OR_MORE,
					ref -> ref.indexedForFilteringAndPartitioning()
						.indexedWithComponents(ReferenceIndexedComponents.REFERENCED_ENTITY))
				.updateVia(session);
			session.getEntitySchemaOrThrowException(TARGET).openForWrite()
				.withReflectedReferenceToEntity("owners", OWNER, LINKED).updateVia(session);
			for (int pk = 1; pk <= 12; pk++) {
				final String label = switch (pk) {
					case 1 -> "amber green copper";
					case 2 -> "green";
					default -> "amber green";
				};
				session.upsertEntity(session.createNewEntity(TARGET, pk)
					.setAttribute("name", Locale.ENGLISH, label)
					.setAttribute("size", pk * 10));
			}
			session.upsertEntity(session.createNewEntity(TARGET, 101).setScope(ARCHIVED)
				.setAttribute("name", Locale.ENGLISH, "copper").setAttribute("size", 1010));
			session.upsertEntity(session.createNewEntity(GROUP, 1)
				.setAttribute("name", Locale.ENGLISH, "silver").setAttribute("available", true));
			session.upsertEntity(session.createNewEntity(TEXTLESS_TARGET, 1)
				.setAttribute("name", Locale.ENGLISH, "plain"));
			session.upsertEntity(session.createNewEntity(COMPOSITION_OWNER, 1)
				.setAttribute("name", Locale.ENGLISH, "plain").setReference("composed", 1));
			final List<String> ownerTerms = List.of("onyx", "jade", "quartz", "opal");
			for (int pk = 1; pk <= 4; pk++) {
				final int target = pk <= 2 ? 1 : pk - 1;
				final String label = "amber green " + ownerTerms.get(pk - 1);
				final EntityBuilder owner = session.createNewEntity(OWNER, pk)
					.setScope(pk == 4 ? ARCHIVED : LIVE)
					.setAttribute("name", Locale.ENGLISH, label)
					.setReference(LABELS, target, row -> row.setGroup(GROUP, 1)
						.setAttribute("note", Locale.ENGLISH, label));
				if (pk == 1) {
					owner.setReference(SINGLE_LABELS, 1, row -> row.setAttribute("note", Locale.ENGLISH, "amber"));
					for (int linked = 1; linked <= 12; linked++) {
						owner.setReference(LINKED, linked);
					}
				}
				session.upsertEntity(owner);
			}
		});
	}

	/** Creates the same root context and telemetry node as production. */
	@Nonnull
	public static QueryPlanningContext context(
		@Nonnull Evita evita, @Nonnull String catalogName, @Nonnull EvitaSessionContract session,
		@Nonnull Query query, @Nullable TextMatchesOccurrenceDemand demand
	) {
		return context(evita, catalogName, session,
			new EvitaRequest(query, OffsetDateTime.now(), EntityReference.class, null), demand);
	}

	/** Plans an already constructed request through the same root context and telemetry setup. */
	@Nonnull
	public static QueryPlanningContext context(
		@Nonnull Evita evita, @Nonnull String catalogName, @Nonnull EvitaSessionContract session,
		@Nonnull EvitaRequest request, @Nullable TextMatchesOccurrenceDemand demand
	) {
		final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(catalogName);
		final EntityCollection collection = (EntityCollection) catalog
			.getCollectionForEntityOrThrowException(request.getEntityType());
		final Map<EntityIndexKey, EntityIndex> indexes = field(collection, "indexes");
		final Map<Integer, EntityIndex> byPk = field(collection, "indexesByPrimaryKey");
		final EvitaSessionContract actualSession = Proxy.isProxyClass(session.getClass()) ?
			field(Proxy.getInvocationHandler(session), "evitaSession") : session;
		final CacheSupervisor cache = field(collection, "cacheSupervisor");
		final QueryTelemetry telemetry = request.isQueryTelemetryRequested() ?
			QueryTelemetry.root(QueryPhase.OVERALL) : null;
		return demand == null ?
			new QueryPlanningContext(catalog, collection, actualSession, request, telemetry, indexes, byPk, cache) :
			new QueryPlanningContext(
				catalog, collection, actualSession, request, telemetry, indexes, byPk, cache, demand
			);
	}

	/** Opens the same isolated planning context as the explanation writer for inspection before plan build. */
	@Nonnull
	public static QueryPlanningContext diagnosticContextOf(@Nonnull QueryPlanningContext context) {
		return context.createEntityDiagnosticContext();
	}

	/** Reads existing private state without adding an accessor used exclusively by tests. */
	@Nullable
	@SuppressWarnings("unchecked")
	public static <T> T field(@Nonnull Object instance, @Nonnull String name) {
		try {
			final Field field = instance.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return (T) field.get(instance);
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(ex);
		}
	}
}
