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

package io.evitadb.api.functional.query;

import io.evitadb.spi.analysis.AnalysisStepParameterDescriptor;
import io.evitadb.spi.analysis.FulltextAnalysisContext;
import io.evitadb.spi.analysis.FulltextAnalysisSide;
import io.evitadb.spi.analysis.FulltextWordsAnalysisOperation;
import io.evitadb.spi.analysis.FulltextWordsAnalysisStepFactory;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * A real query-side words step that passes every word through, except in the chains created while a fault is armed.
 * The production chains of a field are compiled and cached before a test arms a fault, while the text-matching record
 * skips the analyzed replay because this factory is an extension. An armed fault detects an attempt to compile
 * or run a fresh operation. Only the variant-origin fixture places the step.
 */
public final class VariantOriginFaultStep implements FulltextWordsAnalysisStepFactory {
	/** Name the fixture analyzer uses to place the step. */
	static final String NAME = "test-variant-origin-fault";
	/** Fault given to the operations created from now on. */
	private static final AtomicReference<Fault> ARMED = new AtomicReference<>(Fault.NONE);
	/** Operations created while the last armed fault was in force, so a test can tell an unreached fault apart. */
	private static final AtomicInteger ARMED_CREATIONS = new AtomicInteger();

	/** Creates the provider discovered by ServiceLoader in the functional-test classpath. */
	public VariantOriginFaultStep() {
	}

	/**
	 * Runs an action during which newly created operations carry the fault, and disarms it afterwards.
	 * @param fault what operations created during the action do
	 * @param action the work that compiles the faulty chains
	 * @param <T> result of the action
	 * @return the result of the action
	 */
	static <T> T withFault(@Nonnull Fault fault, @Nonnull Supplier<T> action) {
		ARMED_CREATIONS.set(0);
		ARMED.set(fault);
		try {
			return action.get();
		} finally {
			ARMED.set(Fault.NONE);
		}
	}

	/**
	 * Reports how many operations were created while the fault of the last {@link #withFault} call was armed.
	 * @return the creations counted since that call started
	 */
	static int armedCreations() {
		return ARMED_CREATIONS.get();
	}

	@Nonnull
	@Override
	public String getName() {
		return NAME;
	}

	@Nonnull
	@Override
	public List<AnalysisStepParameterDescriptor> getParameters() {
		return List.of();
	}

	@Override
	public void validate(@Nonnull Map<String, Serializable> parameters) {
		// This provider has no parameters.
	}

	@Nonnull
	@Override
	public Set<FulltextAnalysisSide> getSides() {
		return Set.of(FulltextAnalysisSide.QUERY);
	}

	@Nonnull
	@Override
	public Set<String> getIndexSideParameters() {
		return Set.of();
	}

	@Override
	public int getBehaviourVersion() {
		return 1;
	}

	@Nonnull
	@Override
	public FulltextWordsAnalysisOperation create(
		@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
	) {
		final Fault fault = ARMED.get();
		if (fault != Fault.NONE) {
			ARMED_CREATIONS.incrementAndGet();
		}
		return switch (fault) {
			case NONE -> (words, side) -> words;
			case FAIL_TO_COMPILE -> throw new IllegalStateException("The armed fault refuses to build the chain.");
			case FAIL_DURING_REPLAY -> (words, side) -> new TokenFilter(words) {
				@Override
				public boolean incrementToken() {
					throw new IllegalStateException("The armed fault refuses to emit a token.");
				}
			};
			case DROP_TERMS -> (words, side) -> new TokenFilter(words) {
				@Override
				public boolean incrementToken() throws IOException {
					while (this.input.incrementToken()) {
						// Consume the input without forwarding any tokens.
					}
					return false;
				}
			};
			case ALTER_TERMS -> (words, side) -> new TokenFilter(words) {
				private final CharTermAttribute term = addAttribute(CharTermAttribute.class);

				@Override
				public boolean incrementToken() throws IOException {
					if (!this.input.incrementToken()) {
						return false;
					}
					this.term.append('+');
					return true;
				}
			};
		};
	}

	/** What the operations created while the fault is armed do. */
	enum Fault {
		/** Pass every word through. */
		NONE,
		/** Refuse to create the operation, so the chain fails to compile. */
		FAIL_TO_COMPILE,
		/** Append a character to every word, so the chain's terms differ from those of the production chain. */
		ALTER_TERMS,
		/** Emit no terms, so a chain run with this operation would lose every word. */
		DROP_TERMS,
		/** Fail on the first token, so a chain run with this operation fails after it was built. */
		FAIL_DURING_REPLAY
	}
}
