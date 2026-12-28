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

package io.evitadb.index.fulltext;

import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree.BucketCursor;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.analysis.CompiledFulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzer;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerFingerprint;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.spi.analysis.AnalysisStepFactory;
import io.evitadb.spi.analysis.AnalysisStepParameterDescriptor;
import io.evitadb.spi.analysis.FulltextAnalysisContext;
import io.evitadb.spi.analysis.FulltextTokenizerAnalysisOperation;
import io.evitadb.spi.analysis.FulltextTokenizerAnalysisStepFactory;
import io.evitadb.utils.NamingConvention;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.KeywordTokenizer;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;

import static io.evitadb.index.IndexHeapSizeAssertions.readField;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared real schema analysis for low-level fulltext index fixtures. */
public final class FulltextIndexTestSupport {
	/**
	 * Creates a fresh default engine policy for low-level fixtures without schema places. A policy keeps
	 * unsynchronized query-local caches, and test classes run concurrently, so fixtures never share one.
	 */
	@Nonnull
	public static FulltextScoringPolicy defaultScoringPolicy() {
		return new FulltextScoringPolicy(Map.of(), Map.of());
	}

	/** Scores through the production aligned-vector path, then selects a test page. */
	@Nonnull
	public static FulltextPhaseOneScorer.Result scoreTopN(
		@Nonnull int[] candidates, @Nonnull FulltextPhaseOneScorer.Expansion[][] tokens, int topN,
			@Nullable int[][] partEnds
	) {
		final FulltextPhaseOneScorer.Result scores = FulltextPhaseOneScorer.scoreAll(
			candidates, tokens, partEnds, defaultScoringPolicy());
		return FulltextPhaseOneScorer.selectTopN(candidates, scores.composites(), topN, scores.postingsWalked());
	}

	/** Exercises each real posting merge through the same aligned scoring path as production. */
	@Nonnull
	public static FulltextPhaseOneScorer.Result scoreTopN(
		@Nonnull int[] candidates, @Nonnull FulltextPhaseOneScorer.Expansion[][] tokens, int topN,
		@Nonnull FulltextPhaseOneScorer.MergeStrategy strategy
	) {
		final FulltextPhaseOneScorer.Result scores = FulltextPhaseOneScorer.scoreAll(
			candidates, tokens, strategy, null, defaultScoringPolicy());
		return FulltextPhaseOneScorer.selectTopN(candidates, scores.composites(), topN, scores.postingsWalked());
	}

	/** Selects a page only after obtaining the accessor's complete aligned score vector. */
	@Nonnull
	public static FulltextPhaseOneScorer.Result rankedScores(
		@Nonnull FulltextScoreAccessor accessor, @Nonnull int[] candidates, int topN
	) {
		final FulltextPhaseOneScorer.Result scores = accessor.getFulltextScores(candidates, Map.of());
		return FulltextPhaseOneScorer.selectTopN(candidates, scores.composites(), topN, scores.postingsWalked());
	}

	/** The schema shared by fixtures with no custom analysis definitions. */
	public static final CatalogSchemaContract SCHEMA = CatalogSchema._internalBuild(
		"test", NamingConvention.generate("test"), null, EnumSet.allOf(CatalogEvolutionMode.class),
		EmptyEntitySchemaAccessor.INSTANCE);
	/** Keeps the fixture chains reachable for the duration of the test JVM. */
	private static final FulltextAnalyzerRegistry REGISTRY = new FulltextAnalyzerRegistry(new AnalysisStepRegistry());

	/** Prevents construction of this fixture utility. */
	private FulltextIndexTestSupport() { }

	/** Returns the fixture's Czech text chains. */
	@Nonnull
	public static CompiledFulltextAnalyzer testAnalyzer() {
		return REGISTRY.getCompiledAnalyzer(SCHEMA, "text", Locale.forLanguageTag("cs"));
	}

	/**
	 * Returns the fixture's verbatim chains: the built-in `text` analyzer under {@link Locale#ROOT}, which only splits
	 * with the standard tokenizer and lowercases - no stop words, no stemming. A lower-case word written through it is
	 * the term it indexes, so a fixture can place exact terms through the write path production takes.
	 */
	@Nonnull
	public static CompiledFulltextAnalyzer exactAnalyzer() {
		return REGISTRY.getCompiledAnalyzer(SCHEMA, "text", Locale.ROOT);
	}

	/**
	 * Builds a real keyword chain that keeps unpaired surrogates in its whole-value term. The wrapper still applies
	 * Unicode NFC. The caller owns and closes `indexSurface()`; every chain refers to that same analyzer instance, the
	 * surface chains included - a keyword chain has no stemmer, so its terms carry no pre-stem capture and the
	 * surface-form lane records nothing for them.
	 */
	@Nonnull
	public static CompiledFulltextAnalyzer keywordAnalyzer() {
		final FulltextAnalyzer chain = new FulltextAnalyzer("keyword", new KeywordAnalyzer());
		return new CompiledFulltextAnalyzer(
			chain, chain, List.of(), chain, chain, chain, chain, chain, chain, chain,
			new FulltextAnalyzerFingerprint(0L, 0L), Set.of(),
			List.of()
		);
	}

	/** Registers a fixture field, preserving an explicitly chosen pivot on subsequent lookups. */
	public static int registerField(@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key) {
		final int id = index.getFieldId(key);
		return id == FulltextIndex.UNKNOWN_FIELD_ID ? registerField(index, key, 25.0) : id;
	}

	/** Registers a fixture field with an explicit pivot. */
	public static int registerField(@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key, double pivot) {
		return registerField(index, key, pivot, null);
	}

	/** Registers a fixture field with its extraction expression and real analyzer identity. */
	public static int registerField(
		@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key, double pivot, @Nullable String expression
	) {
		final CompiledFulltextAnalyzer analyzer = testAnalyzer();
		return index.getOrAssignFieldId(key, "text", analyzer.fingerprint().index(),
			analyzer.fingerprint().wordPhase(), pivot, expression);
	}

	/** Registers a fixture field with the identity of the verbatim chains of {@link #exactAnalyzer()}. */
	public static int registerExactField(@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key, double pivot) {
		final CompiledFulltextAnalyzer analyzer = exactAnalyzer();
		return index.getOrAssignFieldId(key, "text", analyzer.fingerprint().index(),
			analyzer.fingerprint().wordPhase(), pivot, null);
	}

	/**
	 * Indexes the words as the entity's one value of the field, through {@link #exactAnalyzer()} and against the
	 * field's own pivot: every word becomes a posting of the entity, a word repeated `n` times a posting of term
	 * frequency `n`, and the value is as long as it has words.
	 */
	public static void addWords(
		@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key, int primaryKey, @Nonnull String... words
	) {
		index.addValue(key, primaryKey, exactAnalyzer(), fieldPivot(index, key), null, String.join(" ", words));
	}

	/**
	 * Removes the entity's value of the field written by {@link #addWords} - every distinct word it holds has to be
	 * passed, and passing each once is enough.
	 */
	public static void removeWords(
		@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key, int primaryKey, @Nonnull String... words
	) {
		index.removeValue(key, primaryKey, exactAnalyzer(), fieldPivot(index, key), String.join(" ", words));
	}

	/**
	 * Returns the posting list of exactly the passed term, read the way the query path looks a term up: a walk from the
	 * term itself, whose first key is the term when the field holds it. The answer is a read-only view of the
	 * dictionary's own storage, valid until the next write; empty when the field does not hold the term.
	 */
	@Nonnull
	public static Bitmap postingsOf(@Nonnull FulltextIndex index, int fieldId, @Nonnull String term) {
		final Bitmap[] found = {EmptyBitmap.INSTANCE};
		index.forEachTerm(fieldId, term, (visited, postings, impacts) -> {
			if (visited.equals(term)) {
				found[0] = postings;
			}
			return false;
		});
		return found[0];
	}

	/**
	 * Returns the impacts of exactly the passed term, aligned with {@link #postingsOf}, read the way the query path
	 * reads them; empty when the field does not hold the term.
	 */
	@Nonnull
	public static byte[] impactsOf(@Nonnull FulltextIndex index, int fieldId, @Nonnull String term) {
		final byte[][] found = {new byte[0]};
		index.forEachTerm(fieldId, term, (visited, postings, impacts) -> {
			if (visited.equals(term)) {
				found[0] = impacts.toArray();
			}
			return false;
		});
		return found[0];
	}

	/** Counts the (field, term) keys of the dictionary - the terms of every field, retired ones included. */
	public static int termCount(@Nonnull FulltextIndex index) {
		final int[] count = new int[1];
		for (int fieldId = 0; fieldId < index.getFieldCount(); fieldId++) {
			index.forEachTerm(fieldId, "", (term, postings, impacts) -> {
				count[0]++;
				return true;
			});
		}
		return count[0];
	}

	/** Returns a registered fixture's chosen pivot, or the schema default for a new field. */
	public static double fieldPivot(@Nonnull FulltextIndex index, @Nonnull FulltextFieldKey key) {
		final int id = index.getFieldId(key);
		return id == FulltextIndex.UNKNOWN_FIELD_ID ? 25.0 : index.getLengthPivot(id);
	}

	/**
	 * Returns how many compiled analyzers a registry retains. Retention is the registry's private bookkeeping and it
	 * exposes no count, so the tests bounding it read the field by name - here, in one place, failing with the field
	 * to follow when it is renamed.
	 */
	public static int retainedAnalyzerCount(@Nonnull FulltextAnalyzerRegistry registry) {
		try {
			final Field compiled = FulltextAnalyzerRegistry.class.getDeclaredField("compiled");
			compiled.setAccessible(true);
			return ((Map<?, ?>) compiled.get(registry)).size();
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError(
				"The retained analyzers are read from FulltextAnalyzerRegistry#compiled - follow its rename here.", ex
			);
		}
	}

	/**
	 * Returns the reference count of every (folded, stem) pair of a word phase, keyed `folded NUL stem`. A pair holds
	 * one record whatever display spellings its values had - the first one seen stays - so the value is the pair's
	 * count. The production cursor exposes no counter, so the counts are read from the surface dictionary by name.
	 */
	@Nonnull
	public static Map<String, Long> surfaceReferenceCounts(@Nonnull FulltextIndex index, long wordPhase) {
		return surfaceReferenceCounts(index, wordPhase, false);
	}

	/** Optionally appends the stored field generation suffix to each pair, separated by a NUL. */
	@Nonnull
	@SuppressWarnings("unchecked")
	public static Map<String, Long> surfaceReferenceCounts(
		@Nonnull FulltextIndex index, long wordPhase, boolean includeOwners
	) {
		final Map<String, Long> result = new TreeMap<>();
		final Integer phase = index.getWordPhaseIds().get(wordPhase);
		if (phase == null) {
			return result;
		}
		try {
			final Field field = FulltextIndex.class.getDeclaredField("surfaceForms");
			field.setAccessible(true);
			final TransactionalBucketBPlusTree<String> tree = (TransactionalBucketBPlusTree<String>) field.get(index);
			final String prefix = FulltextTermKeys.fieldPrefix(phase) + '\0';
			final BucketCursor<String> cursor = tree.cursor(prefix);
			final FulltextIndex.SurfaceFormCursor decoded = index.requiredSurfaceFormCursor(wordPhase, "", false);
			while (cursor.next() && cursor.value().startsWith(prefix)) {
				assertTrue(decoded.next());
				final String pair = folded(decoded) + '\0' + stem(decoded);
				final String suffix = includeOwners ? cursor.value().substring(cursor.value().lastIndexOf('\0')) : "";
				assertNull(result.put(pair + suffix, cursor.longRecordId()), "Duplicate surface entry");
			}
			return result;
		} catch (ReflectiveOperationException ex) {
			throw new AssertionError("Follow FulltextIndex#surfaceForms when renaming it.", ex);
		}
	}

	/** Copies the folded lookup word of the cursor's current pair out of its reused buffer. */
	@Nonnull
	public static String folded(@Nonnull FulltextIndex.SurfaceFormCursor cursor) {
		return cursor.foldedCharacters().toString();
	}

	/** Copies the index stem of the cursor's current pair out of its reused buffer. */
	@Nonnull
	public static String stem(@Nonnull FulltextIndex.SurfaceFormCursor cursor) {
		return cursor.stemCharacters().toString();
	}

	/** Describes the cursor's current pair as `folded/stem`, the lookup half of a persisted surface entry. */
	@Nonnull
	public static String foldedAndStem(@Nonnull FulltextIndex.SurfaceFormCursor cursor) {
		return folded(cursor) + "/" + stem(cursor);
	}

	/**
	 * Collects the index's changed surface pages and decodes one word phase's entries from them. Unlike
	 * {@link #persistedSurfaceEntries(Iterable, int)}, this consumes the dirty-page emission, so a later collection
	 * sees only the pages written after this call.
	 */
	@Nonnull
	public static List<String> collectPersistedSurfaceEntries(@Nonnull FulltextIndex index, long wordPhase) {
		return persistedSurfaceEntries(index.collectChangedSurfaceFormPages().changedPages(),
			index.getWordPhaseIds().get(wordPhase));
	}

	/**
	 * Decodes retained persistence-fixture pages independently of the production cursor. The caller captures pages
	 * at a flush boundary and retains them across clean reads; this method never consumes dirty-page emissions.
	 * Explicit empty components and escaped NUL/SOH are distinct from omitted identity-stem/display components.
	 *
	 * @param pages surface pages captured at a flush boundary
	 * @param shortPhase short word-phase id whose keys are decoded; keys of every other phase are skipped
	 * @return one `folded/stem/display` entry per key, an omitted stem or display expanded to the folded form,
	 * ordered by encoded key
	 */
	@Nonnull
	public static List<String> persistedSurfaceEntries(
		@Nonnull Iterable<FulltextIndex.SurfaceFormPage> pages, int shortPhase
	) {
		final String prefix = FulltextTermKeys.fieldPrefix(shortPhase);
		final Map<String, String> result = new TreeMap<>();
		for (final FulltextIndex.SurfaceFormPage page : pages) {
			for (final String key : page.keys()) {
				final String[] components = key.split("\0", -1);
				assertEquals(5, components.length, "Surface keys include their field generations.");
				if (components[0].equals(prefix)) {
					final String folded = decodePersistedSurfaceComponent(components[1]);
					final String stem = components[2].isEmpty() ? folded
						: decodePersistedSurfaceComponent(components[2]);
					final String display = components[3].isEmpty() ? folded
						: decodePersistedSurfaceComponent(components[3]);
					result.put(key, folded + "/" + stem + "/" + display);
				}
			}
		}
		return new ArrayList<>(result.values());
	}

	/** Decodes the fixture's escaped component, including the dedicated explicit-empty marker. */
	@Nonnull
	private static String decodePersistedSurfaceComponent(@Nonnull String component) {
		if (component.equals("\1\3")) {
			return "";
		}
		return component.replace("\1\1", "\0").replace("\1\2", "\1");
	}

	/**
	 * Returns an analyzer registry over the service-loaded built-in steps and the passed test steps; the caller closes
	 * it.
	 */
	@Nonnull
	static FulltextAnalyzerRegistry analyzerRegistryWith(@Nonnull AnalysisStepFactory... testSteps) {
		final List<AnalysisStepFactory> factories = new ArrayList<>();
		ServiceLoader.load(AnalysisStepFactory.class).forEach(factories::add);
		factories.addAll(List.of(testSteps));
		return new FulltextAnalyzerRegistry(new AnalysisStepRegistry(factories));
	}

	/**
	 * Makes the index forget the short id of a word phase its current fields still use - a state no production path
	 * produces, which the guards on phase lookups exist to refuse. The id map is private, so it is reached by name.
	 *
	 * @param index the index to corrupt
	 * @param wordPhase the persistent word-phase fingerprint whose short id is dropped
	 */
	public static void forgetWordPhase(@Nonnull FulltextIndex index, long wordPhase) {
		((Map<?, ?>) readField(index, "wordPhaseIds")).remove(wordPhase);
	}

	/**
	 * A real keyword tokenizer step: the whole value is one token, so a fixture can index characters - NUL and SOH
	 * included - that the standard tokenizer would split on or drop.
	 */
	static final class KeywordFactory implements FulltextTokenizerAnalysisStepFactory {
		/** The step name a fixture language refers to. */
		static final String NAME = "test-keyword";

		@Nonnull
		@Override
		public String getName() { return NAME; }
		@Nonnull
		@Override
		public List<AnalysisStepParameterDescriptor> getParameters() { return List.of(); }
		@Override
		public void validate(@Nonnull Map<String, Serializable> parameters) { }
		@Nonnull
		@Override
		public Set<String> getIndexSideParameters() { return Set.of(); }
		@Override
		public int getBehaviourVersion() { return 1; }
		@Nonnull
		@Override
		public FulltextTokenizerAnalysisOperation create(
			@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
		) {
			return KeywordTokenizer::new;
		}
	}

}
