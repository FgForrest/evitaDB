/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

package io.evitadb.store.catalog;

import io.evitadb.spi.store.catalog.header.HeaderInfoSupplier;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.OptionalInt;

/**
 * Supplies the existing collection counters and index keys when flushing rewritten storage parts.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@RequiredArgsConstructor
class NoChangeHeaderInfoSupplier implements HeaderInfoSupplier {
	private final EntityCollectionFileHeader entityCollectionHeader;

	@Override
	public int getLastAssignedPrimaryKey() {
		return this.entityCollectionHeader.lastPrimaryKey();
	}

	@Override
	public int getLastAssignedIndexKey() {
		return this.entityCollectionHeader.lastEntityIndexPrimaryKey();
	}

	@Override
	public int getLastAssignedInternalPriceId() {
		return this.entityCollectionHeader.lastInternalPriceId();
	}

	@Nonnull
	@Override
	public OptionalInt getGlobalIndexPrimaryKey() {
		return this.entityCollectionHeader.globalEntityIndexPrimaryKey() == null ?
			OptionalInt.empty() :
			OptionalInt.of(this.entityCollectionHeader.globalEntityIndexPrimaryKey());
	}

	@Nonnull
	@Override
	public List<Integer> getIndexPrimaryKeys() {
		return this.entityCollectionHeader.usedEntityIndexPrimaryKeys();
	}
}
