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

package io.evitadb.api.proxy;

import io.evitadb.annotation.Internal;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.Assert;

/**
 * Tells the editors stored by a session whether that session closed without storing their changes. After a write
 * the editor takes its changes for stored, so storing it again after a rollback would silently skip them.
 *
 * The session hands the same instance to every editor that it stores, and an editor keeps only the instance of its
 * last write. An editor stored by two sessions that are open at the same time therefore notices the failure of
 * the later one only.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Internal("shared by custom contract editors and the session that stores them")
public final class EditorWriteOutcome {
	/** Set when the session closes without a confirmed commit, possibly by another thread. */
	private volatile boolean discarded;

	/** Marks the writes of the session as lost. Must be called before the client learns about the failed close. */
	public void discard() {
		this.discarded = true;
	}

	/**
	 * Verifies that the editor may be stored again.
	 *
	 * @throws EvitaInvalidUsageException when the session of its last write did not commit
	 */
	public void checkReusable() {
		Assert.isTrue(
			!this.discarded,
			"This object was stored in a transaction that did not commit, so it cannot be stored again. " +
				"Read or create the entity again and repeat your changes."
		);
	}
}
