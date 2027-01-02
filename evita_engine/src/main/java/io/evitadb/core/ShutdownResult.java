/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2027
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

package io.evitadb.core;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Immutable outcome at the engine shutdown deadline. A timeout remains visible even if cleanup later succeeds.
 *
 * @param status outcome of the shutdown attempt
 * @param phase last shutdown phase reached
 * @param failure cause of failed cleanup, if available
 */
public record ShutdownResult(@Nonnull Status status, @Nonnull Phase phase, @Nullable Throwable failure) {
	/** Outcome observed within the configured budget. */
	public enum Status {
		CLOSED, TIMED_OUT, FAILED
	}

	/** Operation in progress when the result was recorded. */
	public enum Phase {
		STARTING, HANDOVERS, SESSIONS, CATALOGS, MUTATIONS, EXECUTORS, STORAGE
	}
}
