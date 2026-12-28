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

package io.evitadb.performance.fulltext.state;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.analysis.CompiledFulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.performance.setup.EvitaCatalogReusableSetup;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.apache.commons.io.FileUtils;
import org.openjdk.jmh.annotations.*;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static io.evitadb.api.query.QueryConstraints.associatedDataContent;
import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.api.query.QueryConstraints.dataInLocales;
import static io.evitadb.performance.setup.BenchmarkForkArgs.*;

/**
 * Add and remove one sampled title and HTML body on a populated in-memory index. Supply a working copy
 * via `storageDirectory`, `catalogName`, `entityType` and `locale`. Opening even a read-only catalog writes
 * its bootstrap. The source closes before warmup. Compare the same sample across revisions with `-prof gc`.
 */
@State(Scope.Thread)
@Threads(1)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgsAppend = {
	ADD_OPENS, OPEN_LANG, ADD_OPENS, OPEN_LANG_INVOKE, ADD_OPENS, OPEN_MATH, ADD_OPENS, OPEN_UTIL
})
public class FulltextDocumentWriteBenchmark {
	/** Complete the same mix of short and long documents in every invocation. */
	private static final int SAMPLE_SIZE = 64;

	@Param({""}) public String storageDirectory;
	@Param({""}) public String catalogName;
	@Param({""}) public String entityType;
	@Param({"cs"}) public String locale;
	@Param({"name"}) public String titleField;
	@Param({"description"}) public String bodyField;
	@Param({"1000"}) public int documents;

	private final FulltextIndex index = new FulltextIndex();
	private final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry());
	private final Document[] sample = new Document[SAMPLE_SIZE];
	private FulltextFieldKey titleKey;
	private FulltextFieldKey bodyKey;
	private CompiledFulltextAnalyzer text;
	private CompiledFulltextAnalyzer html;

	/**
	 * Draw documents without replacement, reserving a disjoint sample for the timed operations.
	 *
	 * @throws IOException if the temporary work directory cannot be created or removed
	 */
	@Setup
	public void setup() throws IOException {
		if (this.storageDirectory.isBlank() || this.catalogName.isBlank() || this.entityType.isBlank()
			|| this.locale.isBlank() || this.documents < 1) {
			throw new IllegalArgumentException("Specify a catalog copy, collection, locale and document count.");
		}
		final Locale language = Locale.forLanguageTag(this.locale);
		this.text = this.registry.getCompiledAnalyzer(FulltextAnalysisTestSupport.SCHEMA, "text", language);
		this.html = this.registry.getCompiledAnalyzer(FulltextAnalysisTestSupport.SCHEMA, "html-text", language);
		final Path work = Files.createTempDirectory("evita-document-write-");
		try (final Evita evita = new Evita(FulltextCatalogFixture.createConfiguration(
			Path.of(this.storageDirectory), work, true, 8
		))) {
			EvitaCatalogReusableSetup.awaitCatalogAlive(evita, this.catalogName);
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(this.catalogName);
			final int[] ids = catalog.getCollectionForEntityOrThrowException(this.entityType)
				.getGlobalIndex().getAllPrimaryKeys().getArray().clone();
			try (final EvitaSessionContract session = evita.createReadOnlySession(this.catalogName)) {
				populate(session, ids, language);
			}
		} finally {
			FileUtils.deleteDirectory(work.toFile());
		}
	}

	/**
	 * @param session source catalog reader
	 * @param ids private copy of collection keys to shuffle
	 * @param language locale of the title and any localized body
	 */
	private void populate(@Nonnull EvitaSessionContract session, @Nonnull int[] ids, @Nonnull Locale language) {
		final EntitySchemaContract schema = session.getEntitySchemaOrThrowException(this.entityType);
		final boolean associated = schema.getAssociatedData(this.bodyField).isPresent();
		final boolean localized = associated ? schema.getAssociatedData(this.bodyField).orElseThrow().isLocalized()
			: schema.getAttribute(this.bodyField).orElseThrow().isLocalized();
		this.titleKey = FulltextFieldKey.attribute(this.titleField);
		this.bodyKey = associated ? FulltextFieldKey.associatedData(this.bodyField)
			: FulltextFieldKey.attribute(this.bodyField);
		final EntityContentRequire[] fetch = associated ?
			new EntityContentRequire[]{attributeContent(this.titleField), associatedDataContent(this.bodyField),
				dataInLocales(language)} :
			new EntityContentRequire[]{attributeContent(this.titleField, this.bodyField), dataInLocales(language)};
		final Random random = new Random(42);
		int count = 0;
		for (int i = 0; i < ids.length; i++) {
			final int offset = i + random.nextInt(ids.length - i);
			final int id = ids[offset];
			ids[offset] = ids[i];
			final SealedEntity entity = session.getEntity(this.entityType, id, fetch).orElseThrow();
			final Serializable title = entity.getAttribute(this.titleField, language);
			final Serializable body = associated ?
				(localized ? entity.getAssociatedData(this.bodyField, language)
					: entity.getAssociatedData(this.bodyField)) :
				(localized ? entity.getAttribute(this.bodyField, language) : entity.getAttribute(this.bodyField));
			if (title instanceof String name && !name.isBlank()
				&& body instanceof String content && !content.isBlank()) {
				final Document document = new Document(id, name, content);
				if (count < this.documents) {
					add(document);
				} else {
					this.sample[count - this.documents] = document;
				}
				if (++count == this.documents + this.sample.length) {
					return;
				}
			}
		}
		throw new IllegalStateException("Insufficient nonblank title and body pairs. Found " + count);
	}

	/**
	 * @param document source values to analyze and index under their original entity key
	 */
	private void add(@Nonnull Document document) {
		this.index.addValue(this.titleKey, document.id(), this.text, 25, null, document.title());
		this.index.addValue(this.bodyKey, document.id(), this.html, 100, null, document.body());
	}

	/**
	 * @return the index after adding and removing the entire sample, timed per document
	 */
	@Benchmark
	@OperationsPerInvocation(SAMPLE_SIZE)
	@Nonnull
	public FulltextIndex addAndRemove() {
		for (final Document document : this.sample) {
			add(document);
			this.index.removeValue(this.titleKey, document.id(), this.text, 25, document.title());
			this.index.removeValue(this.bodyKey, document.id(), this.html, 100, document.body());
		}
		return this.index;
	}

	/** The sample is disjoint from the resident documents. No temporary posting may survive a cycle. */
	@TearDown
	public void tearDown() {
		this.registry.close();
		final int title = this.index.getFieldId(this.titleKey);
		final int body = this.index.getFieldId(this.bodyKey);
		for (final Document document : this.sample) {
			if (this.index.hasIndexedValue(title, document.id()) || this.index.hasIndexedValue(body, document.id())) {
				throw new IllegalStateException("A sampled document remained indexed after removal.");
			}
		}
	}

	/**
	 * @param id original primary key
	 * @param title localized plain text
	 * @param body raw HTML
	 */
	private record Document(int id, @Nonnull String title, @Nonnull String body) {
	}
}
