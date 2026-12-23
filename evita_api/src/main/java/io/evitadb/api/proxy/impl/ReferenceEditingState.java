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

package io.evitadb.api.proxy.impl;

import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor.ReferenceBuilder;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;

/**
 * Holds the original reference, its pending changes and the outcome of the last write.
 * The contracts handed out by one entity for the same reference share this mutable state.
 * Callers must serialize edits across those contracts because the state is not thread-safe.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
final class ReferenceEditingState implements Serializable {
	/** Serialization version of the editing state. */
	@Serial private static final long serialVersionUID = 1L;

	/** Reference before the pending edits. */
	@Nonnull ReferenceContract reference;
	/** Builder initialized on the first edit. */
	@Nullable ReferenceBuilder builder;
	/** Outcome of the write that published the last edits. */
	@Nullable transient EditorWriteOutcome writeOutcome;

	/**
	 * Creates an editing state for the supplied reference.
	 *
	 * @param reference the starting reference
	 */
	ReferenceEditingState(@Nonnull ReferenceContract reference) {
		this.reference = reference;
	}

	/**
	 * Returns the reference including pending changes.
	 *
	 * @return the reference as currently edited
	 */
	@Nonnull
	ReferenceContract currentReference() {
		return this.builder == null ? this.reference : this.builder;
	}
}
