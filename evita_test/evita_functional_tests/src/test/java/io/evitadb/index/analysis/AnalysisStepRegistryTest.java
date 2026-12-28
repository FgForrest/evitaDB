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


package io.evitadb.index.analysis;

import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.spi.analysis.AnalysisStepFactory;
import io.evitadb.spi.analysis.AnalysisStepParameterDescriptor;
import io.evitadb.spi.analysis.FulltextAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextTokenizerAnalysisStepFactory;
import io.evitadb.spi.analysis.FulltextWordsAnalysisStepFactory;
import io.evitadb.spi.analysis.NormalizingAnalysisStepFactory;
import io.evitadb.spi.analysis.StringNormalizationStep;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises installed provider discovery, capability checks and diagnostic parameter validation. */
@DisplayName("Analysis step registry")
@Tag(ENGINE)
@Tag(SCHEMA)
class AnalysisStepRegistryTest {
	/** The production discovery path must find the classpath/JPMS providers for all four built-ins. */
	@Test
	@DisplayName("should discover all built-in providers")
	void shouldDiscoverBuiltIns() {
		final AnalysisStepRegistry registry = new AnalysisStepRegistry();
		for (final AnalysisStep step : List.of(lowercase(), asciiFolding(), trim(), removeCharacters("-"))) {
			assertEquals(step.name(), registry.resolve(step).getName());
		}
		final AnalysisStepParameterDescriptor descriptor =
			registry.resolve(removeCharacters("-")).getParameters().get(0);
		assertEquals("characters", descriptor.name());
		assertSame(String.class, descriptor.type());
		assertTrue(descriptor.required());
		assertFalse(descriptor.description().isBlank());
	}

	/** The production discovery path must find the fulltext built-ins, each as a provider of its step's phase. */
	@Test
	@DisplayName("should discover the built-in fulltext providers")
	@Tag(FULLTEXT)
	void shouldDiscoverBuiltInFulltextProviders() {
		final AnalysisStepRegistry registry = new AnalysisStepRegistry();

		final FulltextAnalysisStepFactory tokenizer = registry.resolveFulltext(standardTokenizer());

		assertEquals(STANDARD_TOKENIZER, tokenizer.getName());
		assertInstanceOf(FulltextTokenizerAnalysisStepFactory.class, tokenizer);
		for (final AnalysisStep step : List.of(
			lowercase(), asciiFolding(), stopWords(czechStopWords()), czechStemming()
		)) {
			final FulltextAnalysisStepFactory factory = registry.resolveFulltext(step);
			assertEquals(step.name(), factory.getName());
			assertInstanceOf(FulltextWordsAnalysisStepFactory.class, factory, step.name());
		}
		assertSame(
			registry.resolve(lowercase()), registry.resolveFulltext(lowercase()),
			"one provider serves both the normalization and the fulltext analyzers"
		);
	}

	/**
	 * The view retains the validated provider instances, excludes normalization-only factories and lists the
	 * providers in name order whatever order they were registered in.
	 */
	@Test
	@DisplayName("enumerates immutable fulltext providers in name order")
	@Tag(FULLTEXT)
	void shouldEnumerateFulltextFactories() {
		final List<FulltextAnalysisStepFactory> installed = new AnalysisStepRegistry().getFulltextFactories();
		final FulltextAnalysisStepFactory first = installed.get(0);
		final FulltextAnalysisStepFactory second = installed.get(1);
		final AnalysisStepFactory normalization = factory("normalization-only", UnaryOperator.identity());

		final AnalysisStepRegistry registry = new AnalysisStepRegistry(List.of(second, normalization, first));

		assertEquals(List.of(first, second), registry.getFulltextFactories());
		assertSame(first, registry.getFulltextFactories().getFirst());
		assertThrows(UnsupportedOperationException.class, () -> registry.getFulltextFactories().clear());
		final List<String> names = installed.stream().map(AnalysisStepFactory::getName).toList();
		assertEquals(names.stream().sorted().toList(), names);
	}

	/** Provider conflicts, missing capabilities and invalid descriptions fail before compilation. */
	@Nested
	@DisplayName("Provider resolution and validation")
	class ProviderResolution {
		/** Reversing provider discovery order must produce the same refusal, never an arbitrary winner. */
		@Test
		@DisplayName("should reject duplicate names deterministically")
		void shouldRejectDuplicateNames() {
			final AnalysisStepFactory first = new LowercaseAnalysisStepFactory();
			final AnalysisStepFactory second = factory("lowercase", UnaryOperator.identity());
			final String forward = assertThrows(EvitaInvalidUsageException.class,
				() -> new AnalysisStepRegistry(List.of(first, second))).getMessage();
			final String reverse = assertThrows(EvitaInvalidUsageException.class,
				() -> new AnalysisStepRegistry(List.of(second, first))).getMessage();
			assertEquals(forward, reverse);
			assertTrue(forward.contains("Duplicate analysis step `lowercase`"));
			assertTrue(forward.contains(first.getClass().getName()));
			assertTrue(forward.contains(second.getClass().getName()));
		}

		/** An unavailable name has a separate diagnostic from an installed provider with invalid parameters. */
		@Test
		@DisplayName("should identify an unknown step")
		void shouldRejectUnknownStep() {
			assertTrue(assertThrows(EvitaInvalidUsageException.class,
				() -> new AnalysisStepRegistry().resolve(normalizingStep("absent")))
				.getMessage().contains("Unknown analysis step `absent`"));
		}

		/** Fulltext-only factories may be installed but cannot serve a normalization declaration. */
		@Test
		@DisplayName("should refuse a factory without normalizer capability")
		void shouldRefuseNonNormalizingFactory() {
			final AnalysisStepRegistry registry = new AnalysisStepRegistry(List.of(new AnalysisStepFactory() {
				/** {@inheritDoc} */
				@Nonnull
				@Override
				public String getName() { return "tokenize"; }
				/** {@inheritDoc} */
				@Nonnull
				@Override
				public List<AnalysisStepParameterDescriptor> getParameters() { return List.of(); }
				/** {@inheritDoc} */
				@Override
				public void validate(@Nonnull Map<String, Serializable> parameters) { }
			}));
			assertTrue(assertThrows(EvitaInvalidUsageException.class,
				() -> registry.resolve(normalizingStep("tokenize"))).getMessage().contains("not usable as a normalizer")
			);
		}

		/** Required, typed, nonempty and unknown parameters must all fail with the offending step named. */
		@Test
		@DisplayName("should reject invalid parameter names types and values")
		void shouldRejectInvalidParameters() {
			final AnalysisStepRegistry registry = new AnalysisStepRegistry();
			for (final AnalysisStep description : List.of(
				normalizingStep("remove-characters"), normalizingStep("remove-characters", parameter("characters", 1)),
				normalizingStep("remove-characters", parameter("characters", "")),
				normalizingStep("remove-characters", parameter("characters", "-"), parameter("extra", true)),
				normalizingStep("lowercase", parameter("locale", "tr")),
				normalizingStep("trim", parameter("extra", true)),
				normalizingStep("ascii-folding", parameter("extra", true))
			)) {
				final String message = assertThrows(EvitaInvalidUsageException.class,
					() -> registry.resolve(description)).getMessage();
				assertTrue(message.contains("Invalid parameters"));
				assertTrue(message.contains(description.name()));
			}
		}
	}

	/** Normalizers share the registry's array-element validation with fulltext steps. */
	@Test
	@DisplayName("should reject null array elements in normalization parameters")
	void shouldRejectNullNormalizationArrayElements() {
		final NormalizingAnalysisStepFactory provider = new NormalizingAnalysisStepFactory() {
			@Nonnull
			@Override
			public String getName() { return "test-null-array-normalizer"; }

			@Nonnull
			@Override
			public List<AnalysisStepParameterDescriptor> getParameters() {
				return List.of(new AnalysisStepParameterDescriptor("values", String[].class, true, "Values"));
			}

			@Override
			public void validate(@Nonnull Map<String, Serializable> parameters) {
				fail("Null elements must be refused before provider validation.");
			}

			@Nonnull
			@Override
			public StringNormalizationStep create(
				@Nonnull Map<String, Serializable> parameters, @Nullable Locale foldLocale
			) {
				return input -> input;
			}
		};
		final AnalysisStepRegistry registry = new AnalysisStepRegistry(List.of(provider));
		final EvitaInvalidUsageException error = assertThrows(EvitaInvalidUsageException.class,
			() -> registry.compile(List.of(normalizingStep(provider.getName(),
				parameter("values", new String[]{"valid", null}))), Locale.ROOT));
		assertTrue(error.getMessage().contains(provider.getName()));
		assertTrue(error.getMessage().contains("values"));
		assertTrue(error.getMessage().contains("null array elements"));
	}

	/** Fulltext declarations are refused with the same distinctions as normalization ones. */
	@Nested
	@DisplayName("Fulltext resolution")
	@Tag(FULLTEXT)
	class FulltextResolution {
		/** The registry used by every test of this group. */
		private final AnalysisStepRegistry registry = new AnalysisStepRegistry();

		/** An unavailable name has its own diagnostic. */
		@Test
		@DisplayName("should identify an unknown step")
		void shouldIdentifyUnknownStep() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> this.registry.resolveFulltext(wordsStep("absent"))
			);

			assertTrue(exception.getMessage().contains("Unknown analysis step `absent`"), exception.getMessage());
		}

		/** A normalizing-only step is installed but cannot serve a fulltext analyzer. */
		@Test
		@DisplayName("should refuse a normalizing-only step")
		void shouldRefuseNormalizingOnlyStep() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> this.registry.resolveFulltext(trim())
			);

			assertTrue(
				exception.getMessage().contains("`trim` is not usable in a fulltext analyzer"), exception.getMessage()
			);
		}

		/** A stop-words step naming no word list is refused by the registry's parameter check. */
		@Test
		@DisplayName("should refuse stop words without a list")
		void shouldRefuseStopWordsWithoutList() {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class, () -> this.registry.resolveFulltext(wordsStep(STOP_WORDS))
			);

			assertTrue(exception.getMessage().contains("Missing required parameter `words`"), exception.getMessage());
		}

		/** Mistyped, empty and unknown parameters must all fail with the offending step named. */
		@Test
		@DisplayName("should reject invalid parameter names types and values")
		void shouldRejectInvalidFulltextParameters() {
			for (final AnalysisStep description : List.of(
				wordsStep(STOP_WORDS, parameter(WORDS, 1)),
				wordsStep(STOP_WORDS, parameter(WORDS, new String[0])),
				wordsStep(STOP_WORDS, parameter(WORDS, new String[]{CZECH_STOP_WORDS}), parameter("extra", true)),
				tokenizerStep(STANDARD_TOKENIZER, parameter("extra", true)),
				wordsStep(CZECH_STEMMING, parameter(PROTECTED_WORDS, "brands")),
				wordsStep(CZECH_STEMMING, parameter(PROTECTED_WORDS, new String[0])),
				wordsStep(CZECH_STEMMING, parameter("extra", true)),
				wordsStep(LOWERCASE, parameter("extra", true))
			)) {
				final String message = assertThrows(
					EvitaInvalidUsageException.class, () -> this.registry.resolveFulltext(description)
				).getMessage();

				assertTrue(message.contains("Invalid parameters"), message);
				assertTrue(message.contains(description.name()), message);
			}
		}
	}

	/** Factory validation remains effective when a provider is invoked directly instead of through the registry. */
	@Test
	@DisplayName("should validate parameters before creating a built-in operation")
	void shouldValidateDirectFactoryCreation() {
		for (final NormalizingAnalysisStepFactory factory : List.of(
			new LowercaseAnalysisStepFactory(), new AsciiFoldingAnalysisStepFactory(),
			new TrimAnalysisStepFactory(), new RemoveCharactersAnalysisStepFactory()
		)) {
			assertThrows(EvitaInvalidUsageException.class, () -> factory.validate(Map.of("unexpected", "x")));
			assertThrows(EvitaInvalidUsageException.class, () -> factory.create(Map.of("unexpected", "x"), null));
		}
	}

	/** A supplementary removal must preserve another character sharing its high surrogate. */
	@Test
	@DisplayName("should remove code points rather than UTF-16 units")
	void shouldRemoveCodePoints() {
		final StringNormalizationStep operation = new RemoveCharactersAnalysisStepFactory().create(
			Map.of("characters", "😀😀"), (Locale) null);
		assertEquals("😁", operation.apply("😀😁😀"));
		final String unchanged = new String("😁");
		assertSame(unchanged, operation.apply(unchanged));
	}

	/**
	 * Provides deterministic custom operations for registry tests without changing the installed provider set.
	 *
	 * @param name step name the factory is registered under
	 * @param operation normalization applied by every step the factory creates, regardless of parameters or fold locale
	 * @return factory accepting no parameters
	 */
	@Nonnull
	static NormalizingAnalysisStepFactory factory(@Nonnull String name, @Nonnull UnaryOperator<String> operation) {
		return new NormalizingAnalysisStepFactory() {
			/** {@inheritDoc} */
			@Nonnull
			@Override
			public String getName() { return name; }
			/** {@inheritDoc} */
			@Nonnull
			@Override
			public List<AnalysisStepParameterDescriptor> getParameters() { return List.of(); }
			/** {@inheritDoc} */
			@Override
			public void validate(@Nonnull Map<String, Serializable> parameters) {
				if (!parameters.isEmpty()) {
					throw new EvitaInvalidUsageException("No parameters accepted.");
				}
			}
			/** {@inheritDoc} */
			@Nonnull
			@Override
			public StringNormalizationStep create(
				@Nonnull Map<String, Serializable> parameters, @Nullable Locale foldLocale
			) {
				return operation::apply;
			}
		};
	}
}
