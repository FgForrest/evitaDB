/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

import io.evitadb.core.cache.FormulaCacheSupervisor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Gives functional tests outside `io.evitadb.core` access to the formula cache counters.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class FormulaCacheStatisticsAccess {
	/** Prevents instantiation of this test utility. */
	private FormulaCacheStatisticsAccess() {
	}

	/**
	 * Reads the current formula cache statistics for an engine.
	 *
	 * @param evita the engine whose formula cache counters and state to read
	 * @return the cache counters and state, or null when no formula cache is configured
	 */
	@Nullable
	public static FormulaCacheSupervisor.Statistics of(@Nonnull Evita evita) {
		return evita.getFormulaCacheStatistics();
	}
}
