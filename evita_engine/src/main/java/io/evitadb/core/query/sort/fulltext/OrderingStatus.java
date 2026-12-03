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

package io.evitadb.core.query.sort.fulltext;

/** The outcome of one planned relevance ordering during an execution. */
public enum OrderingStatus {
	/** The plan found no text score source, so it emitted no sorter. */
	NO_TEXT_SOURCE,
	/**
	 * The sorter was planned, but the chain never reached it in this execution: an earlier sorter filled the page, or
	 * the offset lay past the last record.
	 */
	NOT_REACHED,
	/** The sorter ran after the ordering window was exhausted. */
	NO_WINDOW,
	/**
	 * The window was open but the sorter received no candidate keys - also when the predicate of its segment selected
	 * none of the keys the chain handed to the segment.
	 */
	NO_CANDIDATES,
	/** The sorter received keys but none was in its ranked scopes. */
	NOTHING_IN_SCOPE,
	/** The sorter evaluated candidates but none scored. */
	NONE_MATCHED,
	/** At least one candidate scored. */
	RANKED
}
