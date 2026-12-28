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

package io.evitadb.performance.fulltext;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.CacheOptions;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ExportOptions;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import org.apache.commons.io.FileUtils;
import org.openjdk.jmh.annotations.*;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.performance.setup.BenchmarkForkArgs.*;

/**
 * Measures the cost of projecting matching brands onto many products through the embedded planner.
 * Use `-p matchingBrands=1,2,1000` to compare one owner run with interleaved runs of equal strength.
 * Product 1 must never appear. The final product alone refers to a stronger match, so its position
 * distinguishes relevance ordering from the plain primary key order.
 * Run `java -jar benchmarks.jar ReferenceFanOutBenchmark -p owners=1000,10000,100000 -prof gc`.
 */
@State(org.openjdk.jmh.annotations.Scope.Thread)
@Threads(1)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgsAppend = {
	ADD_OPENS, OPEN_LANG, ADD_OPENS, OPEN_LANG_INVOKE, ADD_OPENS, OPEN_MATH, ADD_OPENS, OPEN_UTIL
})
public class ReferenceFanOutBenchmark {
	private static final String CATALOG = "referenceFanOut";
	private static final int PAGE_SIZE = 20;

	/** Number of products referencing the shared brands, excluding the two controls. */
	@Param({"1000", "10000"})
	public int owners;

	/** Shared brands, excluding the stronger match. Two gives each brand every other product. */
	@Param({"1"})
	public int matchingBrands;

	private Path directory;
	private Evita evita;
	private EvitaSessionContract session;
	private Query plainQuery;
	private Query rankedQuery;

	/**
	 * Build a fresh catalog, disable formula caching and verify both prepared queries before warmup.
	 *
	 * @throws IOException if the temporary catalog cannot be created or cleaned up
	 */
	@Setup
	public void setup() throws IOException {
		if (this.matchingBrands < 1 || this.owners < this.matchingBrands) {
			throw new IllegalArgumentException("Provide at least one shared brand and at least one product per brand.");
		}
		this.directory = Files.createTempDirectory("evita-reference-fanout-");
		try {
			this.evita = new Evita(EvitaConfiguration.builder()
				.server(ServerOptions.builder().transactionTimeoutInMilliseconds(600_000).build())
				.storage(StorageOptions.builder().storageDirectory(this.directory.resolve("data"))
					.workDirectory(this.directory.resolve("work")).build())
				.export(new FileSystemExportOptions(
					true, ExportOptions.DEFAULT_SIZE_LIMIT_BYTES, ExportOptions.DEFAULT_HISTORY_EXPIRATION_SECONDS,
					this.directory.resolve("export")
				))
				.cache(CacheOptions.builder().enabled(false).build())
				.build());
			this.evita.defineCatalog(CATALOG);
			this.evita.updateCatalog(CATALOG, writer -> {
				writer.defineEntitySchema("Brand").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("name", String.class, attr -> attr.localized().searchable())
					.updateVia(writer);
				writer.defineEntitySchema("Product").withoutGeneratedPrimaryKey().withLocale(Locale.ENGLISH)
					.withAttribute("title", String.class, attr -> attr.localized())
					.withReferenceToEntity("brand", "Brand", Cardinality.ZERO_OR_ONE, ref -> ref.indexedForFiltering())
					.updateVia(writer);
				writer.createNewEntity("Brand", 1).setAttribute("name", Locale.ENGLISH, "amber").upsertVia(writer);
				writer.createNewEntity("Brand", 2).setAttribute("name", Locale.ENGLISH, "silver").upsertVia(writer);
				writer.createNewEntity("Brand", 3).setAttribute("name", Locale.ENGLISH, "amber amber amber")
					.upsertVia(writer);
				for (int i = 1; i < this.matchingBrands; i++) {
					writer.createNewEntity("Brand", i + 3).setAttribute("name", Locale.ENGLISH, "amber")
						.upsertVia(writer);
				}
				for (int i = 1; i <= this.owners + 1; i++) {
					final int slot = (i - 2) % this.matchingBrands;
					final int sharedBrand = slot == 0 ? 1 : slot + 3;
					writer.createNewEntity("Product", i).setAttribute("title", Locale.ENGLISH, "lamp")
						.setReference("brand", i == 1 ? 2 : sharedBrand).upsertVia(writer);
				}
				writer.createNewEntity("Product", this.owners + 2).setAttribute("title", Locale.ENGLISH, "lamp")
					.setReference("brand", 3).upsertVia(writer);
				writer.goLiveAndClose();
			});
			this.session = this.evita.createReadOnlySession(CATALOG);
			this.plainQuery = prepare(false);
			this.rankedQuery = prepare(true);
			verify(plain(), false);
			verify(ranked(), true);
		} catch (RuntimeException | Error failure) {
			tearDown();
			throw failure;
		}
	}

	/**
	 * @param ranked whether the planner must project the brand score onto each owner
	 * @return the first page query with a completed search token
	 */
	@Nonnull
	private static Query prepare(boolean ranked) {
		return query(
			collection("Product"),
			filterBy(entityLocaleEquals(Locale.ENGLISH), referenceHaving("brand", entityHaving(textMatches("amber ")))),
			ranked ? orderBy(relevanceText()) : null,
			require(page(1, PAGE_SIZE))
		);
	}

	/**
	 * Check tie breaking and exclusion of the nonmatching product.
	 *
	 * @param response first page to verify
	 * @param ranked whether the stronger match should appear first
	 */
	private void verify(@Nonnull EvitaResponse<EntityReference> response, boolean ranked) {
		if (response.getTotalRecordCount() != this.owners + 1 ||
			response.getRecordData().size() != Math.min(PAGE_SIZE, this.owners + 1)) {
			throw new IllegalStateException("Unexpected matching product count.");
		}
		for (int i = 0; i < response.getRecordData().size(); i++) {
			final int expected = ranked ? (i == 0 ? this.owners + 2 : i + 1) : i + 2;
			if (response.getRecordData().get(i).getPrimaryKey() != expected) {
				throw new IllegalStateException("Unexpected first page of matching products.");
			}
		}
	}

	/**
	 * @return matching owners paged without scoring
	 */
	@Benchmark
	@Nonnull
	public EvitaResponse<EntityReference> plain() {
		return this.session.query(this.plainQuery, EntityReference.class);
	}

	/**
	 * @return matching owners ranked by the shared brand score
	 */
	@Benchmark
	@Nonnull
	public EvitaResponse<EntityReference> ranked() {
		return this.session.query(this.rankedQuery, EntityReference.class);
	}

	/**
	 * Close readers before the embedded engine and remove this trial's files.
	 *
	 * @throws IOException if the temporary directory cannot be deleted
	 */
	@TearDown
	public void tearDown() throws IOException {
		try (final Evita engine = this.evita; final EvitaSessionContract reader = this.session) {
			// Resources span the entire trial.
		} finally {
			FileUtils.deleteDirectory(this.directory.toFile());
		}
	}
}
