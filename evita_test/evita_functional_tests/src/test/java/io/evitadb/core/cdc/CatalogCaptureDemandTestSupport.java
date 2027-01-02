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


package io.evitadb.core.cdc;

import io.evitadb.api.EvitaContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.dataType.ContainerType;
import io.evitadb.test.Entities;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Runs the same large-transaction capture scenario through the embedded API and the Java driver.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class CatalogCaptureDemandTestSupport {

	/**
	 * Commits 3,000 entities in one transaction and waits for a one-at-a-time subscriber to receive them in order.
	 * Writes run in-process so the driver scenario spends its transport time on capture delivery.
	 *
	 * @param reader embedded engine or client registering the subscription
	 * @param writer engine committing the transaction
	 * @throws ExecutionException    if the subscriber receives an error or the stream ends early
	 * @throws InterruptedException if the waiting test thread is interrupted
	 */
	public static void assertLargeTransactionDelivered(@Nonnull EvitaContract reader, @Nonnull Evita writer)
		throws ExecutionException, InterruptedException {
		final String catalog = "testCatalogCaptureDemand";
		final int entityCount = 3_000;
		writer.defineCatalog(catalog);
		try {
			writer.updateCatalog(catalog, session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute("code", String.class)
					.updateVia(session);
				session.goLiveAndClose();
			});
			final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
				.content(ChangeCaptureContent.HEADER)
				.criteria(
					ChangeCatalogCaptureCriteria.builder()
						.dataArea(site -> site.entityType(Entities.PRODUCT).containerType(ContainerType.ENTITY))
						.build()
				)
				.build();
			final CompletableFuture<Void> allReceived = new CompletableFuture<>();
			final AtomicInteger received = new AtomicInteger();
			try (final ChangeCapturePublisher<ChangeCatalogCapture> publisher = reader.queryCatalog(
				catalog, session -> {
					return session.registerChangeCatalogCapture(request);
				}
			)) {
				publisher.subscribe(
					new Subscriber<ChangeCatalogCapture>() {
						private Subscription subscription;

						@Override
						public void onSubscribe(@Nonnull Subscription subscription) {
							this.subscription = subscription;
							subscription.request(1);
						}

						@Override
						public void onNext(@Nonnull ChangeCatalogCapture capture) {
							// the entities are written in the order of their primary keys, starting with one
							assertEquals(received.get() + 1, capture.entityPrimaryKey());
							if (received.incrementAndGet() == entityCount) {
								allReceived.complete(null);
							} else {
								this.subscription.request(1);
							}
						}

						@Override
						public void onError(@Nonnull Throwable throwable) {
							allReceived.completeExceptionally(throwable);
						}

						@Override
						public void onComplete() {
							allReceived.completeExceptionally(
								new AssertionError("Stream completed after " + received.get() + " captures")
							);
						}
					}
				);
				writer.updateCatalog(
					catalog,
					session -> {
						for (int i = 1; i <= entityCount; i++) {
							session.upsertEntity(
								session.createNewEntity(Entities.PRODUCT, i).setAttribute("code", "p" + i)
							);
						}
					},
					CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
				);
				try {
					allReceived.get(30, TimeUnit.SECONDS);
				} catch (TimeoutException ex) {
					fail("Received " + received.get() + " of " + entityCount + " captures before delivery stalled", ex);
				}
			}
		} finally {
			writer.deleteCatalogIfExists(catalog);
		}
	}

	/**
	 * Prevents construction of this test utility.
	 */
	private CatalogCaptureDemandTestSupport() {
	}

}
