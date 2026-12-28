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

import org.apache.lucene.util.Attribute;

import javax.annotation.Nonnull;

/** Carries the diagnostic chain's stemming boundary and the current token's origin. */
interface FulltextVariantOriginAttribute extends Attribute {
	/**
	 * Reports whether the query chain has a stemming operation.
	 * @return true when capture is before stemming
	 */
	boolean stems();

	/**
	 * Records the token at the capture boundary.
	 * @param characters unstemmed characters in the final lookup space, empty when no single comparison is available
	 */
	void capture(@Nonnull CharSequence characters);

	/**
	 * Reports whether the current token reached the capture boundary.
	 * @return true even when normalized characters are unavailable
	 */
	boolean captured();

	/**
	 * Provides the normalized characters recorded at the capture boundary.
	 * @return borrowed characters, empty when unavailable
	 */
	@Nonnull
	CharSequence preStem();

	/**
	 * Records the spelling emitted by a built-in synonym step and clears the source token's capture.
	 * A following stemmer captures the synonym as its own input. After the stemmer there is no further capture,
	 * so the synonym is reported as unstemmed.
	 * @param spelling characters as emitted by the synonym step
	 */
	void markSynonym(@Nonnull CharSequence spelling);

	/**
	 * Reports whether the current state carries a built-in synonym emission.
	 * @return true when a synonym spelling was recorded
	 */
	boolean synonym();

	/**
	 * Provides the spelling recorded by the last built-in synonym step to emit this token.
	 * @return borrowed characters, empty when unmarked
	 */
	@Nonnull
	CharSequence synonymSpelling();
}
