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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/** Receives one query token with its available origin information. */
@FunctionalInterface
interface AnalyzedVariantConsumer {
	/**
	 * Accepts a token and its diagnostic state.
	 * @param term emitted term
	 * @param synonym whether the token type denotes a synonym
	 * @param provenance whether the stream carries the diagnostic attribute
	 * @param stemmed whether the token passed stemming, or null when unavailable
	 * @param preStem unstemmed text in final lookup space, or null when unavailable; borrowed during this callback
	 * @param synonymSpelling spelling marked by the built-in synonym step, or null when unmarked;
	 *                        borrowed during this callback
	 * @param startOffset token start in the NFC-normalized input
	 * @param endOffset exclusive token end in the NFC-normalized input
	 * @param positionIncrement token position increment
	 */
	void accept(
		@Nonnull String term, boolean synonym, boolean provenance, @Nullable Boolean stemmed,
		@Nullable CharSequence preStem, @Nullable CharSequence synonymSpelling,
		int startOffset, int endOffset, int positionIncrement
	);
}
