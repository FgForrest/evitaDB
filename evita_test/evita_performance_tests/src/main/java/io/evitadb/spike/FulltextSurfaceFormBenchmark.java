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

package io.evitadb.spike;

import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextIndex;
import io.evitadb.index.fulltext.FulltextIndex.SurfaceFormCursor;
import io.evitadb.index.fulltext.analysis.CompiledFulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.test.fulltext.FulltextAnalysisTestSupport;
import org.openjdk.jmh.annotations.*;

import javax.annotation.Nonnull;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static io.evitadb.index.fulltext.FulltextFieldKey.attribute;

/**
 * Measures surface ownership through the public index API. Each write operation includes two analyses,
 * posting updates and surface maintenance for the same twenty words. Compare the same method and owner
 * count across revisions with `-prof gc`. A new owner also creates and drops postings for its field.
 *
 * Run with `java -cp evita_test/evita_performance_tests/target/benchmarks.jar
 * org.openjdk.jmh.Main FulltextSurfaceFormBenchmark -prof gc` after packaging each revision.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class FulltextSurfaceFormBenchmark {
	private static final String DOCUMENT =
		"acorn amber anchor apple apricot arrow atlas autumn almond apron " +
		"agate album arch armchair antenna airport axle animal alpine avenue";
	private static final int WORDS = 20;
	private static final double PIVOT = 25.0;

	/** Fields owning every measured word at the start and end of each cycle. */
	@Param({"1", "2", "16"})
	public int owners;

	private final FulltextIndex index = new FulltextIndex();
	private final FulltextAnalyzerRegistry registry = new FulltextAnalyzerRegistry(new AnalysisStepRegistry());
	private final FulltextFieldKey additional = attribute("additional");
	private final int[] hit = new int[1];
	private final int[] miss = new int[1];
	private FulltextFieldKey existing;
	private CompiledFulltextAnalyzer analyzer;

	/** Seed one document per owner and keep the additional field registered with an unrelated posting. */
	@Setup
	public void setup() {
		this.analyzer = this.registry.getCompiledAnalyzer(FulltextAnalysisTestSupport.SCHEMA, "text", Locale.ROOT);
		for (int i = 0; i < this.owners; i++) {
			this.existing = attribute("field" + i);
			this.index.addValue(this.existing, 1, this.analyzer, PIVOT, null, DOCUMENT);
		}
		this.index.addValue(this.additional, 1, this.analyzer, PIVOT, null, "zebra");
		this.hit[0] = this.index.getFieldId(this.existing);
		this.miss[0] = this.index.getFieldId(this.additional);
		verifyMembership();
	}

	/** Verify the restored ownership and release the compiled analysis chain. */
	@TearDown
	public void tearDown() {
		try {
			verifyMembership();
			if (!existingOwner() || !newOwner()) {
				throw new IllegalStateException("A write cycle failed to add or remove the temporary document.");
			}
			verifyMembership();
		} finally {
			this.registry.close();
		}
	}

	/**
	 * Increment and decrement one field's counts. One owner exercises the unshared path.
	 *
	 * @return whether the document appeared and disappeared as expected
	 */
	@Benchmark
	public boolean existingOwner() {
		return cycle(this.existing, this.hit[0]);
	}

	/**
	 * Add and drop a field from every spelling. One initial owner exercises both representation transitions.
	 *
	 * @return whether the document appeared and disappeared as expected
	 */
	@Benchmark
	public boolean newOwner() {
		return cycle(this.additional, this.miss[0]);
	}

	/**
	 * Reuse the same primary key so the measured state stays bounded throughout the trial.
	 *
	 * @param field field receiving the temporary document
	 * @param id registered generation of that field
	 * @return whether both mutations changed the length table as expected
	 */
	private boolean cycle(@Nonnull FulltextFieldKey field, int id) {
		this.index.addValue(field, 2, this.analyzer, PIVOT, null, DOCUMENT);
		final boolean added = this.index.hasIndexedValue(id, 2);
		this.index.removeValue(field, 2, this.analyzer, PIVOT, DOCUMENT);
		return added && !this.index.hasIndexedValue(id, 2);
	}

	/**
	 * Walk the twenty spellings, checking the last owner and a registered nonowner for each.
	 *
	 * @return number of hits with any unexpected matches counted negatively
	 */
	@Benchmark
	public int cursorMembership() {
		final SurfaceFormCursor cursor = this.index.requiredSurfaceFormCursor(
			this.analyzer.fingerprint().wordPhase(), "a", false
		);
		int matches = 0;
		while (cursor.next()) {
			matches += cursor.belongsToAny(this.hit) ? 1 : 0;
			matches -= cursor.belongsToAny(this.miss) ? 1 : 0;
		}
		return matches;
	}

	/** Fail outside measurement if the analyzer or mutations change the expected surface population. */
	private void verifyMembership() {
		if (cursorMembership() != WORDS) {
			throw new IllegalStateException("Unexpected surface membership after indexing the fixture.");
		}
	}
}
