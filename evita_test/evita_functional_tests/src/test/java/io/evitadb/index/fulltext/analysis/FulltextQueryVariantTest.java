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

package io.evitadb.index.fulltext.analysis;

import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.exception.GenericEvitaInternalError;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.Tokenizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/** Exercises the labelled query variant as a value independent of the list it was built from. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Labelled query variant")
class FulltextQueryVariantTest {
	/** Later changes to the caller's list do not reach the variant, and its own list stays read-only. */
	@Test
	@DisplayName("Keeps a read-only copy of the synonym spellings it was built with")
	void shouldCopySynonymSpellingsWhenRecordIsBuilt() {
		final List<String> spellings = new ArrayList<>(List.of("coats"));
		final FulltextQueryVariant variant =
			new FulltextQueryVariant("coat", FulltextVariantOrigin.SYNONYM, null, spellings);

		spellings.add("jackets");

		assertEquals(List.of("coats"), variant.synonymSpellings());
		assertThrows(UnsupportedOperationException.class, () -> variant.synonymSpellings().add("parka"));
	}

	/** Closing the holder must release both chains even when the first close fails. */
	@Test
	@DisplayName("Attempts both analyzer closes and reports the primary failure with the other suppressed")
	void shouldReportDiagnosticCloseFailures() {
		final FulltextQueryVariants variants = new FulltextQueryVariants(
			closingAnalyzer("word"), closingAnalyzer("split word")
		);

		final IllegalStateException failure = assertThrows(IllegalStateException.class, variants::close);
		assertEquals("Failed to close split word.", failure.getMessage());
		assertEquals(1, failure.getSuppressed().length);
		assertEquals(IllegalStateException.class, failure.getSuppressed()[0].getClass());
		assertEquals("Failed to close word.", failure.getSuppressed()[0].getMessage());
	}

	/** A diagnostic token is useless without its text, so a stream that emits one fails the record. */
	@Test
	@DisplayName("Rejects a diagnostic emission without a term attribute")
	void shouldRejectDiagnosticTokenWithoutTerm() {
		try (final FulltextAnalyzer analyzer = new FulltextAnalyzer("missing-term", new Analyzer() {
			@Override
			protected TokenStreamComponents createComponents(String field) {
				return new TokenStreamComponents(new Tokenizer() {
					private boolean emitted;

					@Override
					public boolean incrementToken() {
						if (this.emitted) {
							return false;
						}
						this.emitted = true;
						return true;
					}
				});
			}
		})) {
			assertEquals("Analyzer missing-term emitted a diagnostic token without CharTermAttribute.",
				assertThrows(GenericEvitaInternalError.class,
					() -> analyzer.analyzeVariants("amber", (term, synonym, provenance, stemmed, preStem, spelling,
						start, end, increment) -> fail("An emission without a term must fail."))).getMessage());
		}
	}

	/**
	 * Creates an analyzer that cannot analyze and whose close fails with a message naming it, so a test can tell
	 * which close failure became the primary one.
	 */
	@Nonnull
	private static FulltextAnalyzer closingAnalyzer(@Nonnull String name) {
		return new FulltextAnalyzer(name, new Analyzer() {
			@Override
			protected TokenStreamComponents createComponents(String field) {
				throw new UnsupportedOperationException();
			}

			@Override
			public void close() {
				super.close();
				throw new IllegalStateException("Failed to close " + name + ".");
			}
		});
	}
}
