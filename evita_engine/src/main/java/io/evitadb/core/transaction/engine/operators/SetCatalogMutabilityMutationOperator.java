/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.core.transaction.engine.operators;


import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.mutation.engine.SetCatalogMutabilityMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.UnusableCatalog;
import io.evitadb.core.engine.ExpandedEngineState;
import io.evitadb.core.transaction.engine.AbstractEngineStateUpdater;
import io.evitadb.core.transaction.engine.EngineStateUpdater;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Modifies the mutability state of a specified catalog. This method processes the
 * input mutation to either make the catalog mutable (read-write) or immutable (read-only).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
public class SetCatalogMutabilityMutationOperator
	implements EngineMutationOperator<Void, SetCatalogMutabilityMutation> {

	@Nonnull
	@Override
	public String getOperationName(@Nonnull SetCatalogMutabilityMutation engineMutation) {
		if (engineMutation.isMutable()) {
			return "Setting catalog `" + engineMutation.getCatalogName() + "` to read-write";
		} else {
			return "Setting catalog `" + engineMutation.getCatalogName() + "` to read-only";
		}
	}

	@Nonnull
	@Override
	public ProgressingFuture<Void> applyMutation(
		@Nonnull UUID transactionId,
		@Nonnull SetCatalogMutabilityMutation mutation, @Nonnull Evita evita,
		@Nonnull Consumer<EngineStateUpdater> transitionEngineStateUpdater,
		@Nonnull Consumer<EngineStateUpdater> completionEngineStateUpdater
	) {
		final String catalogName = mutation.getCatalogName();
		return new ProgressingFuture<>(
			0,
			progressingFuture -> {
				final CatalogContract catalog = evita.getCatalogInstanceOrThrowException(catalogName);
				if (catalog instanceof UnusableCatalog unusable && catalog.getCatalogState() != CatalogState.INACTIVE) {
					throw unusable.getRepresentativeException();
				}
				completionEngineStateUpdater.accept(
					new AbstractEngineStateUpdater(transactionId, mutation) {
						@Override
						public ExpandedEngineState apply(long version, @Nonnull ExpandedEngineState state) {
							return updateMutability(catalog, mutation.isMutable(), version, state);
						}
					}
				);
				return null;
			}
		);
	}

	/**
	 * Replays the persisted mutability. An inactive catalog or an active catalog awaiting startup load takes
	 * its flag from engine state when it is loaded. A live catalog can repeat the in-memory toggle safely.
	 *
	 * @param mutation the recorded mutability change
	 * @param targetVersion the version to publish
	 * @param currentState the engine state preceding the change
	 * @param evita the engine carrying out replay
	 * @return the updated state, or empty if the catalog is missing or cannot be loaded
	 */
	@Nonnull
	@Override
	public Optional<ExpandedEngineState> replayCompletionState(
		@Nonnull SetCatalogMutabilityMutation mutation,
		long targetVersion,
		@Nonnull ExpandedEngineState currentState,
		@Nonnull Evita evita
	) {
		final CatalogContract catalog = currentState.getCatalog(mutation.getCatalogName()).orElse(null);
		if (catalog == null || (!(catalog instanceof Catalog) && catalog.getCatalogState() != CatalogState.INACTIVE &&
			!(catalog.getCatalogState() == CatalogState.BEING_ACTIVATED &&
				Arrays.binarySearch(currentState.engineState().activeCatalogs(), mutation.getCatalogName()) >= 0))) {
			return Optional.empty();
		}
		return Optional.of(updateMutability(catalog, mutation.isMutable(), targetVersion, currentState));
	}

	/**
	 * Applies the same read-only flag to the staged engine state and any loaded catalog.
	 *
	 * @param catalog the live catalog or its placeholder before loading
	 * @param mutable whether write sessions should be allowed
	 * @param version the version to publish
	 * @param state the engine state preceding the change
	 * @return the staged engine state carrying the requested flag
	 */
	@Nonnull
	private static ExpandedEngineState updateMutability(
		@Nonnull CatalogContract catalog, boolean mutable, long version, @Nonnull ExpandedEngineState state
	) {
		if (catalog instanceof Catalog liveCatalog) {
			liveCatalog.setReadOnly(!mutable);
		}
		final ExpandedEngineState.Builder builder = ExpandedEngineState.builder(state).withVersion(version);
		return (mutable ? builder.withoutReadOnlyCatalog(catalog) : builder.withReadOnlyCatalog(catalog)).build();
	}

}
