/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.driver;

import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.driver.requestResponse.schema.ClientCatalogSchemaDecorator;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.util.Optional.of;

/**
 * Holds fetched catalog and entity schemas for one catalog schema state. Sessions of the same client
 * share a cache when they open on the same catalog id and schema version. With an older server that
 * omits the version, readers share by catalog id and writers start with a private copy.
 *
 * A session that changes a schema keeps its subsequent reads in a private cache. Each cache also
 * retains specific entity schema versions for decoding fetched entities and evicts unused entries.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
class EvitaEntitySchemaCache {
	/**
	 * The name of the catalog the cache is attached to.
	 */
	@Getter @Nonnull
	private final String catalogName;
	/**
	 * Identifies the catalog incarnation that owns these schemas.
	 */
	private final UUID catalogId;
	/**
	 * Schema version at session creation, if the server provided it and the cache is shared.
	 */
	@Nullable private final Integer catalogSchemaVersion;
	/**
	 * Contains the references to entity schemas indexed by their {@link EntitySchema#getName()}.
	 */
	private final Map<SchemaCacheKey, SchemaWrapper> cachedSchemas = new ConcurrentHashMap<>(64);
	/**
	 * Contains the latest entity schema index.
	 */
	private final AtomicReference<SchemaIndexWrapper> schemaIndex = new AtomicReference<>();
	/**
	 * Contains the timestamp of the last check for entity schemas in {@link #cachedSchemas} being obsolete.
	 */
	private final AtomicLong lastObsoleteCheck = new AtomicLong();

	/**
	 * Creates an empty cache for the given catalog schema state.
	 *
	 * @param catalogName name used to open the catalog
	 * @param catalogId id of the catalog incarnation
	 * @param catalogSchemaVersion schema version at session creation, or null if unknown or session-private
	 */
	public EvitaEntitySchemaCache(
		@Nonnull String catalogName, @Nonnull UUID catalogId, @Nullable Integer catalogSchemaVersion
	) {
		this.catalogName = catalogName;
		this.catalogId = catalogId;
		this.catalogSchemaVersion = catalogSchemaVersion;
	}

	/**
	 * Checks whether a new session can share this cache.
	 *
	 * @param catalogId id reported for the new session
	 * @param catalogSchemaVersion schema version reported for the new session, or null if unavailable
	 * @return whether the catalog ids and the versions match
	 */
	public boolean isOf(@Nonnull UUID catalogId, @Nullable Integer catalogSchemaVersion) {
		return this.catalogId.equals(catalogId) && Objects.equals(this.catalogSchemaVersion, catalogSchemaVersion);
	}

	/**
	 * Tells whether the server reported no schema version for this cache.
	 *
	 * @return true when the cached schemas can be older or newer than those of another session that shares the cache
	 */
	public boolean isUnversioned() {
		return this.catalogSchemaVersion == null;
	}

	/**
	 * Copies the cached schemas into a session-private cache.
	 *
	 * @return an independent cache seeded with the fetched schemas
	 */
	@Nonnull
	EvitaEntitySchemaCache copy() {
		final EvitaEntitySchemaCache copy = new EvitaEntitySchemaCache(this.catalogName, this.catalogId, null);
		copy.cachedSchemas.putAll(this.cachedSchemas);
		copy.schemaIndex.set(this.schemaIndex.get());
		return copy;
	}

	/**
	 * Compares a committed schema version with the state represented by this cache.
	 *
	 * @param catalogSchemaVersion committed schema version
	 * @return whether the known version or cached catalog schema is older than the committed version
	 */
	public boolean isOlderThan(int catalogSchemaVersion) {
		final Integer knownVersion = getKnownCatalogSchemaVersion();
		return knownVersion != null && knownVersion < catalogSchemaVersion;
	}

	/**
	 * Checks whether this cache certainly represents the committed schema version or a later one. Both this method
	 * and {@link #isOlderThan(int)} answer `false` when the version of the cached schemas is not known.
	 *
	 * @param catalogSchemaVersion committed schema version
	 * @return whether the known version or cached catalog schema is at least as recent as the committed version
	 */
	public boolean isUpToDateWith(int catalogSchemaVersion) {
		final Integer knownVersion = getKnownCatalogSchemaVersion();
		return knownVersion != null && knownVersion >= catalogSchemaVersion;
	}

	/**
	 * Returns the version of the catalog schema the cached schemas belong to.
	 *
	 * @return version reported when the cache was created, or the one of the cached catalog schema, null if unknown
	 */
	@Nullable
	private Integer getKnownCatalogSchemaVersion() {
		if (this.catalogSchemaVersion != null) {
			return this.catalogSchemaVersion;
		}
		final SchemaWrapper schema = this.cachedSchemas.get(LatestCatalogSchema.INSTANCE);
		return schema == null ? null : Integer.valueOf(schema.getCatalogSchema().version());
	}

	/**
	 * Tells whether the latest schema of the collection is cached, without fetching it.
	 *
	 * @param entityType name of the collection
	 * @return whether the cache holds the schema
	 */
	public boolean containsEntitySchema(@Nonnull String entityType) {
		return this.cachedSchemas.containsKey(new LatestEntitySchema(entityType));
	}

	/**
	 * Returns the latest known catalog schema on the client side. If it's missing, the schema is retrieved using
	 * `schemaAccessor` lambda and cached.
	 */
	@Nonnull
	public SealedCatalogSchema getLatestCatalogSchema(
		@Nonnull Supplier<CatalogSchema> schemaAccessor,
		@Nonnull EntitySchemaProvider entitySchemaAccessor
	) {
		final long now = System.currentTimeMillis();
		// frequently apply obsolete check
		executeObsoleteCheck(now);
		// attempt to retrieve schema from the client side cache
		final SchemaWrapper schemaWrapper = this.cachedSchemas.get(LatestCatalogSchema.INSTANCE);
		if (schemaWrapper == null) {
			final CatalogSchema schemaRelevantToSession = schemaAccessor.get();
			final SchemaWrapper newCachedValue = new SchemaWrapper(schemaRelevantToSession, now);
			setLatestCatalogSchemaInternal(newCachedValue);
			return new ClientCatalogSchemaDecorator(schemaRelevantToSession, entitySchemaAccessor);
		} else {
			// if found in cache, update last used timestamp
			schemaWrapper.used();
			return new ClientCatalogSchemaDecorator(schemaWrapper.getCatalogSchema(), entitySchemaAccessor);
		}
	}

	/**
	 * Method allows to set passed {@link CatalogSchemaContract} as the latest known catalog schema form. Method should
	 * be used when the catalog schema is freshly fetched from the server side.
	 */
	public void setLatestCatalogSchema(@Nonnull CatalogSchema catalogSchema) {
		setLatestCatalogSchemaInternal(
			new SchemaWrapper(catalogSchema, System.currentTimeMillis())
		);
	}

	/**
	 * Retrieves schema for passed `entityType`. The schema version is compared with the passed required `version`
	 * and if the version doesn't match new schema is retrieved using `schemaAccessor` lambda` and cached.
	 */
	@Nonnull
	public Optional<EntitySchema> getEntitySchema(
		@Nonnull String entityType,
		int version,
		@Nonnull Function<String, Optional<EntitySchema>> schemaAccessor
	) {
		return fetchEntitySchema(
			new EntitySchemaWithVersion(entityType, version),
			schemaWrapper -> schemaWrapper == null || schemaWrapper.getEntitySchema().version() != version,
			schemaAccessor
		);
	}

	/**
	 * Retrieves schema for passed `entityType`. The schema version is compared with the passed required `version`
	 * and if the version doesn't match new schema is retrieved using `schemaAccessor` lambda` and cached.
	 */
	@Nonnull
	public SealedEntitySchema getEntitySchemaOrThrowException(
		@Nonnull String entityType,
		int version,
		@Nonnull Function<String, Optional<EntitySchema>> schemaAccessor,
		@Nonnull Supplier<CatalogSchemaContract> catalogSchemaSupplier
	) {
		return getEntitySchema(entityType, version, schemaAccessor)
			.map(it -> {
				// if currently observed latest entity schema is older than the fetched one, remove it
				getLatestEntitySchema(entityType, schemaAccessor, catalogSchemaSupplier)
					.ifPresent(latestSchema -> {
						if (latestSchema.version() < version) {
							this.schemaIndex.set(null);
							this.cachedSchemas.remove(new LatestEntitySchema(entityType));
						}
					});
				return new EntitySchemaDecorator(catalogSchemaSupplier, it);
			})
			.orElseThrow(() -> new CollectionNotFoundException(entityType));
	}

	/**
	 * Returns the latest known schema for passed `entityType` on the client side. If it's missing, the schema is
	 * retrieved using `schemaAccessor` lambda` and cached.
	 */
	@Nonnull
	public Optional<SealedEntitySchema> getLatestEntitySchema(
		@Nonnull String entityType,
		@Nonnull Function<String, Optional<EntitySchema>> schemaAccessor,
		@Nonnull Supplier<CatalogSchemaContract> catalogSchemaSupplier
	) {
		return fetchEntitySchema(
			new LatestEntitySchema(entityType),
			Objects::isNull,
			schemaAccessor
		)
			.map(it -> new EntitySchemaDecorator(catalogSchemaSupplier, it));
	}

	/**
	 * Method allows to set passed {@link EntitySchemaContract} as the latest known entity schema form. Method should
	 * be used when the entity schema is freshly fetched from the server side.
	 */
	public void setLatestEntitySchema(@Nonnull EntitySchema entitySchema) {
		setLatestEntitySchemaInternal(
			new LatestEntitySchema(entitySchema.getName()),
			new SchemaWrapper(entitySchema, System.currentTimeMillis())
		);
	}

	@Nonnull
	public Map<String, EntitySchemaContract> getLatestEntitySchemaIndex(
		@Nonnull Supplier<Collection<String>> entitySchemaNamesAccessor,
		@Nonnull Function<String, Optional<EntitySchema>> schemaAccessor,
		@Nonnull Supplier<CatalogSchemaContract> catalogSchemaSupplier
	) {
		final long now = System.currentTimeMillis();
		// frequently apply obsolete check
		executeObsoleteCheck(now);
		SchemaIndexWrapper schemaIndexWrapper = this.schemaIndex.get();
		if (schemaIndexWrapper == null || schemaIndexWrapper.isObsolete(now)) {
			final Collection<String> entitySchemaNames = entitySchemaNamesAccessor.get();
			final Map<String, EntitySchemaContract> newIndex = CollectionUtils.createHashMap(entitySchemaNames.size());
			for (String entitySchemaName : entitySchemaNames) {
				getLatestEntitySchema(
					entitySchemaName, schemaAccessor, catalogSchemaSupplier
				).ifPresent(it -> newIndex.put(it.getName(), it));
			}
			schemaIndexWrapper = new SchemaIndexWrapper(newIndex, now);
			this.schemaIndex.set(schemaIndexWrapper);
		}

		return schemaIndexWrapper.getIndex();
	}

	@Nonnull
	private Optional<EntitySchema> fetchEntitySchema(
		@Nonnull EntitySchemaCacheKey cacheKey,
		@Nonnull Predicate<SchemaWrapper> shouldReFetch,
		@Nonnull Function<String, Optional<EntitySchema>> schemaAccessor
	) {
		final long now = System.currentTimeMillis();
		// frequently apply obsolete check
		executeObsoleteCheck(now);
		// attempt to retrieve schema from the client side cache
		final SchemaWrapper schemaWrapper = this.cachedSchemas.get(cacheKey);
		if (shouldReFetch.test(schemaWrapper)) {
			// if not found or versions don't match - re-fetch the contents
			final Optional<EntitySchema> schemaRelevantToSession = schemaAccessor.apply(cacheKey.entityType());
			schemaRelevantToSession.ifPresent(it -> {
				final SchemaWrapper newCachedValue = new SchemaWrapper(it, now);
				this.cachedSchemas.put(
					new EntitySchemaWithVersion(cacheKey.entityType(), it.version()),
					newCachedValue
				);
				setLatestEntitySchemaInternal(cacheKey, newCachedValue);
			});
			return schemaRelevantToSession;
		} else {
			// if found in cache, update last used timestamp
			schemaWrapper.used();
			return of(schemaWrapper.getEntitySchema());
		}
	}

	/**
	 * Entity schemas that hasn't been used for a long time are considered obsolete and are removed from
	 * the cache.
	 *
	 * @param now current date and time
	 */
	private void executeObsoleteCheck(long now) {
		final long lastCheck = this.lastObsoleteCheck.get();
		if (lastCheck + 60 * 1000 < now) {
			if (this.lastObsoleteCheck.compareAndSet(lastCheck, now)) {
				this.cachedSchemas.values().removeIf(entitySchemaWrapper -> entitySchemaWrapper.isObsolete(now));
			}
		}
	}

	/**
	 * Updates the cache with the latest catalog schema provided in the {@code newCachedValue}.
	 * If the schema does not exist for the {@link LatestCatalogSchema#INSTANCE} key, it is added to the cache.
	 * If a schema already exists, it is replaced only if the version in {@code newCachedValue} is newer than the
	 * version of the existing one.
	 *
	 * @param newCachedValue the wrapper containing the new catalog schema and associated details to be added to the cache
	 */
	private void setLatestCatalogSchemaInternal(@Nonnull SchemaWrapper newCachedValue) {
		final SchemaWrapper previousValue = this.cachedSchemas.putIfAbsent(LatestCatalogSchema.INSTANCE, newCachedValue);
		if (previousValue != null && previousValue.getCatalogSchema().version() < newCachedValue.getCatalogSchema().version()) {
			// if the previous value was older, replace it with the new one
			this.cachedSchemas.put(LatestCatalogSchema.INSTANCE, newCachedValue);
		}
	}

	/**
	 * Updates the cache with the latest entity schema provided in the {@code newCachedValue}.
	 * If the schema does not exist for the given {@code cacheKey}, it is added to the cache.
	 * If a schema already exists, it is replaced only if the version in {@code newCachedValue}
	 * is newer than the existing one.
	 *
	 * @param cacheKey the unique key representing the entity schema to be updated
	 * @param newCachedValue the wrapper containing the new entity schema and associated details to be added to the cache
	 */
	private void setLatestEntitySchemaInternal(
		@Nonnull EntitySchemaCacheKey cacheKey,
		@Nonnull SchemaWrapper newCachedValue
	) {
		// initialize the latest known entity schema if missing
		final LatestEntitySchema latestEntitySchema = new LatestEntitySchema(cacheKey.entityType());
		final SchemaWrapper previousValue = this.cachedSchemas.putIfAbsent(latestEntitySchema, newCachedValue);
		// if not missing verify the stored value is really the latest one and if not rewrite it
		if (previousValue != null && previousValue.getEntitySchema().version() < newCachedValue.getEntitySchema().version()) {
			this.cachedSchemas.put(latestEntitySchema, newCachedValue);
		}
	}

	/**
	 * Interface shared among all schema caching keys.
	 */
	private interface SchemaCacheKey {

	}

	/**
	 * Interface providing access to the `entityType` of the cached schema.
	 */
	private interface EntitySchemaCacheKey extends SchemaCacheKey {

		@Nonnull
		String entityType();

	}

	/**
	 * Combines {@link EntitySchema#getName()} with {@link EntitySchema#version()} in single tuple.
	 */
	record EntitySchemaWithVersion(
		@Nonnull String entityType,
		int version
	) implements EntitySchemaCacheKey { }

	/**
	 * Simple entity schema cache key for storing latest (current) entity schema of particular entity type.
	 */
	record LatestEntitySchema(
		@Nonnull String entityType
	) implements EntitySchemaCacheKey {	}

	/**
	 * Simple entity schema cache key for storing latest (current) catalog schema.
	 */
	record LatestCatalogSchema() implements SchemaCacheKey {
		public static final LatestCatalogSchema INSTANCE = new LatestCatalogSchema();
	}

	/**
	 * Combines {@link EntitySchema#getName()} with {@link EntitySchema#version()} in single tuple.
	 */
	static class SchemaWrapper {
		/**
		 * The entity schema is considered obsolete after 4 hours since last usage.
		 */
		private static final long OBSOLETE_INTERVAL = 4L * 60L * 60L * 1000L;
		/**
		 * The entity schema fetched from the server.
		 */
		@Nullable
		private final CatalogSchema catalogSchema;
		/**
		 * The entity schema fetched from the server.
		 */
		@Nullable
		private final EntitySchema entitySchema;
		/**
		 * Date and time ({@link System#currentTimeMillis()} of the moment when the entity schema was fetched from
		 * the server side.
		 */
		@Getter private final long fetched;
		/**
		 * Date and time ({@link System#currentTimeMillis()} of the moment when the entity schema was used for
		 * the last tim.
		 */
		private long lastUsed;

		SchemaWrapper(@Nonnull CatalogSchema catalogSchema, long fetched) {
			this.catalogSchema = catalogSchema;
			this.entitySchema = null;
			this.fetched = fetched;
			this.lastUsed = fetched;
		}

		SchemaWrapper(@Nonnull EntitySchema entitySchema, long fetched) {
			this.catalogSchema = null;
			this.entitySchema = entitySchema;
			this.fetched = fetched;
			this.lastUsed = fetched;
		}

		@Nonnull
		public CatalogSchema getCatalogSchema() {
			Assert.isPremiseValid(this.catalogSchema != null, "Catalog schema is not present in the wrapper.");
			return this.catalogSchema;
		}

		@Nonnull
		public EntitySchema getEntitySchema() {
			Assert.isPremiseValid(this.entitySchema != null, "Entity schema is not present in the wrapper.");
			return this.entitySchema;
		}

		/**
		 * Tracks the moment when the entity schema was used for the last time.
		 */
		void used() {
			this.lastUsed = System.currentTimeMillis();
		}

		/**
		 * Returns TRUE if the entity schema was used long ago (defined by the {@link #OBSOLETE_INTERVAL}.
		 */
		boolean isObsolete(long now) {
			return now - OBSOLETE_INTERVAL > this.lastUsed;
		}

	}

	/**
	 * Contains information about all latest entity schemas together with the fetch timestamp.
	 */
	static class SchemaIndexWrapper {
		/**
		 * The entity schema index is considered obsolete after 4 hours since last usage.
		 */
		private static final long OBSOLETE_INTERVAL = 4L * 60L * 60L * 100L;
		/**
		 * The entity schema index fetched from the server.
		 */
		@Nonnull
		@Getter private final Map<String, EntitySchemaContract> index;
		/**
		 * Date and time ({@link System#currentTimeMillis()} of the moment when the entity schema was fetched from
		 * the server side.
		 */
		@Getter private final long fetched;

		SchemaIndexWrapper(@Nonnull Map<String, EntitySchemaContract> index, long fetched) {
			this.index = index;
			this.fetched = fetched;
		}

		/**
		 * Returns TRUE if the entity schema was used long ago (defined by the {@link #OBSOLETE_INTERVAL}.
		 */
		boolean isObsolete(long now) {
			return now - OBSOLETE_INTERVAL > this.fetched;
		}

	}

}
