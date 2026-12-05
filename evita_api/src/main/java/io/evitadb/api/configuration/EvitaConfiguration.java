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

package io.evitadb.api.configuration;

import io.evitadb.dataType.ClassifierType;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.NetworkUtils;
import lombok.ToString;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * This class is simple DTO object holding general options of the Evita shared for all catalogs (or better - catalog
 * agnostic).
 *
 * @param name        Name of the evitaDB instance with automatically added hash consisting of host name, path of the data
 *                    directory and the timestamp of its creation. This hash allows to correctly distinguish instances even
 *                    if the user leaves configuration defaults and doesn't bother changing the instance name.
 *                    It's used for identification purposes only.
 * @param server      Contains server wide options.
 * @param storage     This field contains all options related to underlying key-value store.
 * @param transaction Contains transaction related options.
 * @param cache       Cache options contain settings crucial for Evita caching and cache invalidation.
 * @param export      Export options contain settings for file export functionality including storage backend selection.
 * @param fulltext    Query-side fulltext options; changes do not require a reindex.
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public record EvitaConfiguration(
	@Nonnull String name,
	@Nonnull ServerOptions server,
	@Nonnull StorageOptions storage,
	@Nonnull TransactionOptions transaction,
	@Nonnull CacheOptions cache,
	@Nonnull ExportOptions export,
	@Nonnull FulltextOptions fulltext
) {
	public static final String DEFAULT_SERVER_NAME = "evitaDB";
	/**
	 * Minimum capacity of the in-memory ring buffers used for transaction conflicts and change data capture.
	 */
	public static final int MIN_RING_BUFFER_CAPACITY = 2;

	/**
	 * Builder for the evitaDB options. Recommended to use to avoid binary compatibility problems in the future.
	 * @return a builder using the built-in defaults
	 */
	@Nonnull
	public static EvitaConfiguration.Builder builder() {
		return new Builder();
	}

	/**
	 * Builder for the evitaDB options. Recommended to use to avoid binary compatibility problems in the future.
	 * @param configuration configuration to copy
	 * @return a builder copying every configuration section
	 */
	@Nonnull
	public static EvitaConfiguration.Builder builder(@Nonnull EvitaConfiguration configuration) {
		return new Builder(configuration);
	}

	/**
	 * Creates a configuration with the built-in fulltext defaults.
	 * @param name instance name
	 * @param server server options
	 * @param storage storage options
	 * @param transaction transaction options
	 * @param cache cache options
	 * @param export export options
	 * @deprecated Use {@link #builder()} to preserve compatibility when new sections are added.
	 */
	@Deprecated(since = "2026.3", forRemoval = true)
	public EvitaConfiguration(
		@Nonnull String name,
		@Nonnull ServerOptions server,
		@Nonnull StorageOptions storage,
		@Nonnull TransactionOptions transaction,
		@Nonnull CacheOptions cache,
		@Nonnull ExportOptions export
	) {
		this(name, server, storage, transaction, cache, export, new FulltextOptions());
	}

	/**
	 * Creates a configuration including the query-side fulltext options.
	 * @param name instance name
	 * @param server server options
	 * @param storage storage options
	 * @param transaction transaction options
	 * @param cache cache options
	 * @param export export options
	 * @param fulltext query-side fulltext options
	 */
	public EvitaConfiguration(
		@Nonnull String name,
		@Nonnull ServerOptions server,
		@Nonnull StorageOptions storage,
		@Nonnull TransactionOptions transaction,
		@Nonnull CacheOptions cache,
		@Nonnull ExportOptions export,
		@Nonnull FulltextOptions fulltext
	) {
		try {
			if (DEFAULT_SERVER_NAME.equals(name)) {
				final LongHashFunction hashFct = LongHashFunction.xx3();
				// We use hash of hostname and storage directory to generate unique server name
				final Path baseDirectoryPath = storage.storageDirectory().normalize();
				createStorageDirectory(baseDirectoryPath);
				final BasicFileAttributes attrs = Files.readAttributes(baseDirectoryPath, BasicFileAttributes.class);
				final long keyServerHash = hashFct.hashLongs(
					new long[]{
						hashFct.hashChars(NetworkUtils.getLocalHostName()),
						hashFct.hashChars(baseDirectoryPath.toAbsolutePath().toString()),
						attrs.creationTime().toMillis()
					}
				);
				this.name = DEFAULT_SERVER_NAME + "-" + Long.toHexString(keyServerHash);
			} else {
				this.name = name;
			}
			ClassifierUtils.validateClassifierFormat(ClassifierType.SERVER_NAME, this.name);
			this.server = server;
			this.storage = storage;
			this.transaction = transaction;
			this.cache = cache;
			this.export = export;
			Assert.notNull(fulltext, "fulltext must not be null.");
			this.fulltext = fulltext;
		} catch (IOException ex) {
			throw new GenericEvitaInternalError("Unable to access storage directory creation time!", ex);
		}
	}

	/**
	 * Creates the storage directory, together with its missing parents, unless it already exists.
	 *
	 * Configurations built at the same moment over one missing directory race on its creation - test classes running
	 * in parallel over the default `./data`, or instances started side by side. A directory that another one creates
	 * in the meantime is therefore accepted, never reported as a failure. Only
	 * `LongRunningStorageDirectoryCreationStressTest` in `evita_long_running_tests` reaches that case; re-measure its
	 * calibration after changing this method.
	 *
	 * @param storageDirectory the storage directory to create
	 * @throws EvitaInvalidUsageException when the directory cannot be created, a regular file in its place included
	 */
	private static void createStorageDirectory(@Nonnull Path storageDirectory) {
		try {
			Files.createDirectories(storageDirectory);
		} catch (IOException ex) {
			throw new EvitaInvalidUsageException("Unable to create storage directory: " + storageDirectory, ex);
		}
	}

	/**
	 * Creates a new EvitaConfiguration with default values.
	 * Export options must be provided as there is no default implementation.
	 *
	 * @param export export options implementation
	 */
	public EvitaConfiguration(@Nonnull ExportOptions export) {
		this(
			DEFAULT_SERVER_NAME,
			new ServerOptions(),
			new StorageOptions(),
			new TransactionOptions(),
			new CacheOptions(),
			export,
			new FulltextOptions()
		);
	}

	/**
	 * Name of the evitaDB instance as it was provided in the configuration file without the automatically added hash.
	 * @return Name of the evitaDB instance without appended hash.
	 */
	@Nonnull
	public String plainName() {
		return this.name.startsWith(DEFAULT_SERVER_NAME + "-") ? DEFAULT_SERVER_NAME : this.name;
	}

	/**
	 * Standard builder pattern implementation.
	 */
	@ToString
	public static class Builder {
		private String name = DEFAULT_SERVER_NAME;
		private ServerOptions server = ServerOptions.builder().build();
		private StorageOptions storage = StorageOptions.builder().build();
		private TransactionOptions transaction = TransactionOptions.builder().build();
		private CacheOptions cache = CacheOptions.builder().build();
		private ExportOptions export = DefaultExportOptions.INSTANCE;
		/** Query-side fulltext options shared by all catalogs. */
		private FulltextOptions fulltext = new FulltextOptions();

		/** Creates a builder with the built-in defaults. */
		Builder() {
		}

		/**
		 * Copies all configuration sections.
		 * @param configuration configuration to copy
		 */
		Builder(@Nonnull EvitaConfiguration configuration) {
			this.name = configuration.name;
			this.server = configuration.server;
			this.storage = configuration.storage;
			this.transaction = configuration.transaction;
			this.cache = configuration.cache;
			this.export = configuration.export;
			this.fulltext = configuration.fulltext;
		}

		/**
		 * Sets the instance name.
		 * @param name instance name
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder name(@Nonnull String name) {
			this.name = name;
			return this;
		}

		/**
		 * Sets the server options.
		 * @param server server options
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder server(@Nonnull ServerOptions server) {
			this.server = server;
			return this;
		}

		/**
		 * Sets the storage options.
		 * @param storage storage options
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder storage(@Nonnull StorageOptions storage) {
			this.storage = storage;
			return this;
		}

		/**
		 * Sets the transaction options.
		 * @param transaction transaction options
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder transaction(@Nonnull TransactionOptions transaction) {
			this.transaction = transaction;
			return this;
		}

		/**
		 * Sets the cache options.
		 * @param cache cache options
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder cache(@Nonnull CacheOptions cache) {
			this.cache = cache;
			return this;
		}

		/**
		 * Sets the export options.
		 * @param export export options
		 * @return this builder
		 */
		@Nonnull
		public EvitaConfiguration.Builder export(@Nonnull ExportOptions export) {
			this.export = export;
			return this;
		}

		/**
		 * Sets the query-side fulltext options.
		 * @param fulltext fulltext options for every catalog
		 * @return this builder
		 */
		@Nonnull
		public Builder fulltext(@Nonnull FulltextOptions fulltext) {
			this.fulltext = fulltext;
			return this;
		}

		/**
		 * Builds the configuration with every selected section.
		 * @return the immutable engine configuration
		 */
		@Nonnull
		public EvitaConfiguration build() {
			return new EvitaConfiguration(
				this.name, this.server, this.storage, this.transaction, this.cache, this.export, this.fulltext
			);
		}

	}

}
