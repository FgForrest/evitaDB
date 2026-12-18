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

package io.evitadb.api.functional.fulltext;

import io.evitadb.spi.analysis.*;
import org.apache.lucene.analysis.charfilter.MappingCharFilter;
import org.apache.lucene.analysis.charfilter.NormalizeCharMap;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Test provider that strips configured ASCII separators using a primitive array parameter. */
public final class PrimitiveArrayWalkthroughTextStep implements FulltextTextAnalysisStepFactory {
	/** Provider name used by the embedded declarations. */
	public static final String NAME = "test-strip-separators";
	/** Parameter containing separator codes. */
	public static final String SEPARATORS = "separators";

	/** Creates the provider for functional-test service discovery. */
	public PrimitiveArrayWalkthroughTextStep() {
	}

	@Nonnull
	@Override
	public String getName() {
		return NAME;
	}

	@Nonnull
	@Override
	public List<AnalysisStepParameterDescriptor> getParameters() {
		return List.of(new AnalysisStepParameterDescriptor(SEPARATORS, int[].class, true, "ASCII separators"));
	}

	@Nonnull
	@Override
	public Set<FulltextAnalysisSide> getSides() {
		return Set.of(FulltextAnalysisSide.INDEX, FulltextAnalysisSide.QUERY);
	}

	@Nonnull
	@Override
	public Set<String> getIndexSideParameters() {
		return Set.of(SEPARATORS);
	}

	@Override
	public int getBehaviourVersion() {
		return 1;
	}

	@Override
	public void validate(@Nonnull Map<String, Serializable> parameters) {
		// The test supplies valid, distinct ASCII separators.
	}

	@Nonnull
	@Override
	public FulltextTextAnalysisOperation create(
		@Nonnull Map<String, Serializable> parameters, @Nonnull FulltextAnalysisContext context
	) {
		final NormalizeCharMap.Builder substitutions = new NormalizeCharMap.Builder();
		for (final int code : (int[]) parameters.get(SEPARATORS)) {
			substitutions.add(Character.toString(code), "");
		}
		final NormalizeCharMap mapping = substitutions.build();
		return (text, side) -> new MappingCharFilter(mapping, text);
	}
}
