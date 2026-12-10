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

package io.evitadb.core.cdc;


import io.evitadb.api.exception.ChangeCaptureResumePositionInvalidException;
import io.evitadb.api.exception.ChangeCaptureResumePositionInvalidException.Reason;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.buffer.RingBuffer.OutsideScopeException;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.cdc.WalReadResult.RetentionFailureFactory;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.UUIDUtil;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Flow;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * A shared publisher implementation for Change Data Capture (CDC) functionality that efficiently distributes
 * catalog change events to multiple subscribers. This class implements the reactive streams pattern through
 * the {@link Flow.Publisher} interface.
 *
 * The publisher maintains a ring buffer of recent changes in memory for efficient access and falls back to
 * reading from the Write-Ahead Log (WAL) when requested changes are no longer in the buffer. It uses a shared
 * predicate to filter mutations that are relevant to the subscribers based on the provided criteria.
 *
 * The cleaner uses per-version subscriber counts to release visible captures older than the lowest
 * version any subscriber still tracks. A fill trims too: when it finds a zero count at the lowest version, it
 * drops that count and releases the visible captures before the next counted version.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public class ChangeCatalogCaptureSharedPublisher implements Flow.Publisher<ChangeCatalogCapture>, AutoCloseable {
	/**
	 * Flag indicating whether this publisher has been closed. Once closed, no new subscriptions
	 * will be accepted and existing ones will be cancelled.
	 */
	private final AtomicBoolean closed = new AtomicBoolean(false);

	/**
	 * Serializes registration, publisher retirement, the lazy creation of the ring buffer and the trims of it - the
	 * cleaner's and the one at the end of a fill - against each other.
	 */
	private final ReentrantLock lock = new ReentrantLock();

	/**
	 * Executor service for handling CDC operations asynchronously. Used to process
	 * change catalog captures and deliver them to subscribers.
	 */
	private final ExecutorService cdcExecutor;

	/**
	 * Consumer that updates statistics of captures sent to the subscriber.
	 */
	@Nonnull private final Consumer<ChangeCatalogCapture> onNextConsumer;

	/**
	 * Consumer that is called when the publisher is closed. This can be used to perform
	 * cleanup operations or notify other components that the publisher is no longer active.
	 */
	@Nonnull private final Consumer<ChangeCatalogCaptureSharedPublisher> onClose;

	/**
	 * Map of active subscriptions, keyed by their unique identifier. This allows
	 * efficient lookup and management of subscriptions.
	 */
	private final Map<UUID, DefaultChangeCaptureSubscription<ChangeCatalogCapture>> subscribers = CollectionUtils.createConcurrentHashMap(64);

	/**
	 * Reference to the current catalog. This is updated whenever a new catalog version
	 * becomes available in the live view.
	 */
	private final AtomicReference<Catalog> currentCatalog;

	/**
	 * Identity of the catalog incarnation this publisher serves, stamped onto every capture it creates. It is constant
	 * for the publisher's lifetime: the publisher belongs to the change observer of one transaction manager, and only
	 * versions of one incarnation share a transaction manager - a replaced catalog closes its observer together with
	 * every publisher in it. The transaction manager refuses a catalog of another incarnation in
	 * {@link io.evitadb.core.transaction.TransactionManager#notifyCatalogPresentInLiveView(Catalog)}, so none can
	 * reach {@link #notifyCatalogPresentInLiveView(Catalog)}. Captures are shared by all subscribers through the ring
	 * buffer, so the identity is stamped once here, never per subscriber.
	 */
	private final UUID catalogId;

	/**
	 * The size of the ring buffer used to store recent change catalog captures.
	 */
	private final int bufferSize;

	/**
	 * Ring buffer that stores recent change catalog captures in memory for efficient access.
	 * When the buffer is full, older entries are evicted.
	 */
	@Nullable
	private ChangeCaptureRingBuffer<ChangeCatalogCapture> lastCaptures;

	/**
	 * The maximum number of change catalog captures that can be buffered for each subscriber.
	 * This helps prevent memory issues when subscribers process data slowly.
	 */
	private final int subscriberBufferSize;

	/**
	 * The criteria used to filter mutations. Only mutations that match these criteria
	 * will be converted to change catalog captures and published to subscribers.
	 */
	private final ChangeCatalogCriteriaBundle criteria;

	/**
	 * A shared predicate created from the criteria, used to efficiently filter mutations.
	 * This predicate is not thread-safe and should only be used from the publisher thread.
	 */
	private final MutationPredicate sharedPredicate;

	/**
	 * Map tracking the number of subscribers for each catalog version. This allows
	 * efficient cleanup of data that is no longer needed by any subscriber - i.e. lowering memory usage.
	 */
	private final ConcurrentSkipListMap<Long, Integer> versionSubscribersCount = new ConcurrentSkipListMap<>();

	/**
	 * Constructs a new shared publisher for change catalog captures.
	 *
	 * @param catalog              the initial catalog to use as a reference point
	 * @param cdcExecutor          the executor service for handling CDC operations asynchronously
	 * @param bufferSize           the size of the ring buffer for storing recent changes, at least 2
	 * @param subscriberBufferSize the size of the buffer for each subscriber
	 * @param criteria             the criteria used to filter mutations for this publisher
	 * @param onNextConsumer       consumer invoked after a capture is sent to a subscriber
	 * @param onClose              consumer invoked with this publisher when it closes
	 */
	public ChangeCatalogCaptureSharedPublisher(
		@Nonnull Catalog catalog,
		@Nonnull ExecutorService cdcExecutor,
		int bufferSize,
		int subscriberBufferSize,
		@Nonnull ChangeCatalogCriteriaBundle criteria,
		@Nonnull Consumer<ChangeCatalogCapture> onNextConsumer,
		@Nonnull Consumer<ChangeCatalogCaptureSharedPublisher> onClose
	) {
		this.currentCatalog = new AtomicReference<>(catalog);
		this.catalogId = catalog.getCatalogId();
		this.cdcExecutor = cdcExecutor;
		this.onNextConsumer = onNextConsumer;
		this.onClose = onClose;
		this.subscriberBufferSize = subscriberBufferSize;
		this.criteria = criteria;
		this.bufferSize = bufferSize;
		// Create a shared predicate that will be used to filter mutations
		this.sharedPredicate = this.criteria.createPredicate(this.catalogId, null, null);
	}

	/**
	 * Notifies the publisher that the provided catalog is now present in the live view.
	 * Updates the currently active catalog, notifies all active subscriptions about the new catalog,
	 * and manages cleanup of expired data in the ring buffer and subscription statistics.
	 * If there are no active subscribers remaining, the publisher is closed.
	 *
	 * The catalog always belongs to the incarnation identified by {@link #catalogId}. That is guarded by
	 * {@link io.evitadb.core.transaction.TransactionManager#notifyCatalogPresentInLiveView(Catalog)} before any
	 * state is touched - a check here could only refuse after the transaction manager had already moved on, and
	 * would abort the change observer's loop over its publishers half-way.
	 *
	 * @param catalog the catalog instance now present in the live view; must not be null
	 */
	public void notifyCatalogPresentInLiveView(@Nonnull Catalog catalog) {
		// we don't actively check for non-closed condition here to speed up the process
		this.currentCatalog.set(catalog);
		if (this.lastCaptures != null) {
			this.lastCaptures.setEffectiveLastCatalogVersion(catalog.getVersion());
		}
		// notify all subscriptions that the catalog is now present in the live view
		// each active subscription is notified to pull new data asynchronously from this instance
		wakeIdleSubscribers();
	}

	/**
	 * Advances this publisher to a catalog published since its creation. The observer calls this after inserting a
	 * newly created publisher into its map, to catch a publication missed during creation.
	 *
	 * While this publisher still holds the catalog it was created with, it adopts the offered catalog whatever its
	 * version: the observer reads it after the insertion, so it is that publication or a later one. That covers a
	 * rename, which republishes the same version as a new instance and closes the storage behind the old one. Once
	 * the publisher holds any other catalog, it adopts only a strictly newer version, so a delayed catch-up never
	 * moves it backwards.
	 *
	 * This method leaves the ring buffer untouched. A publisher that missed a publication also missed that
	 * commit's mutations: {@link #processMutation(CatalogBoundMutation)} starts its ring buffer only at the
	 * leading {@link TransactionMutation} of a later commit. Subscribers read the missed versions from the WAL.
	 * Another subscriber may have joined after insertion but before this catch-up, so when the version advances,
	 * every unfinished subscriber is woken. One with outstanding demand and an empty queue then fills it from the WAL
	 * up to the new catalog version; the others ignore the wake.
	 *
	 * @param createdWith the catalog this publisher was created with, held by the caller only
	 * @param catalog     the catalog currently present in the live view
	 */
	void catchUpWith(@Nonnull Catalog createdWith, @Nonnull Catalog catalog) {
		final Catalog previous = this.currentCatalog.getAndAccumulate(
			catalog,
			(held, offered) -> (held == createdWith || offered.getVersion() > held.getVersion()) ? offered : held
		);
		// a same-version instance, such as a rename, brings no new version to deliver
		if (previous.getVersion() < catalog.getVersion()) {
			wakeIdleSubscribers();
		}
	}

	/**
	 * Wakes unfinished subscriptions that have outstanding demand and an empty delivery queue.
	 *
	 * Publications and the observer's periodic cleaner share this path, so even an idle stream retries a refused
	 * or lost wake-up. {@link DefaultChangeCaptureSubscription#notifySubscriber()} checks eligibility and catches
	 * executor refusals; the next cleaner tick retries them. Filling remains bounded by the published version,
	 * and the subscription's existing lock serializes concurrent delivery attempts. No publisher lock is held here.
	 */
	public void wakeIdleSubscribers() {
		for (final DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription : this.subscribers.values()) {
			if (!subscription.isFinished()) {
				subscription.notifySubscriber();
			}
		}
	}

	/**
	 * Releases every subscription that has already terminated but whose registration is still held here.
	 *
	 * A terminated subscription normally releases itself, but it does so by handing the work to the capture
	 * executor, which refuses the submission both at shutdown and when its bounded queue is full. `finished` is
	 * set by then, so nothing else ever runs for that subscription to retry: the entry stays in
	 * {@link #subscribers} for the lifetime of the process, {@link #versionSubscribersCount} keeps its tracked
	 * version, and the ring buffer can never be trimmed past it.
	 *
	 * This sweep is the guarantee behind that best-effort path. It is driven by the observer's periodic cleaner,
	 * which runs on the scheduler - a ScheduledThreadPoolExecutor with an unbounded delay queue - so it cannot be
	 * starved by the very saturation that causes the leak. It also runs off the delivery path, holding no
	 * subscription lock - so unlike an inline release from a terminal signal it cannot reach this publisher's
	 * lock from under one.
	 *
	 * Each release routes back through {@link #unsubscribe(UUID)}, so there is one implementation of the
	 * bookkeeping rather than a second copy that can drift from it. That also means {@link
	 * #checkSubscribersLeft()} runs once per released subscription; the caller still has to invoke it
	 * explicitly afterwards, because a publisher whose map was already empty releases nothing here.
	 */
	public void cleanFinishedSubscriptions() {
		for (Entry<UUID, DefaultChangeCaptureSubscription<ChangeCatalogCapture>> entry : this.subscribers.entrySet()) {
			final UUID theSubscriptionId = entry.getKey();
			try {
				// The map is the authority, not the subscription's own flag. `releaseIfTerminated` reports that
				// the subscription has terminated, not that this call was the one that released it - a release
				// that ran earlier, or that this call just performed, has already unsubscribed through
				// `onCancellation`. Re-checking the map is what keeps this from calling `unsubscribe` a second
				// time for an entry that is already gone.
				if (entry.getValue().releaseIfTerminated() && this.subscribers.containsKey(theSubscriptionId)) {
					unsubscribe(theSubscriptionId);
				}
			} catch (Throwable releaseException) {
				// one entry must not end the sweep. An escape would skip every later subscription and, through
				// the observer's `removeIf`, every later publisher - and the cleaner driving this is scheduled
				// exactly once at construction and pauses rather than re-plans when its task throws, so a single
				// escape would remove this guarantee for the lifetime of the process.
				log.error(
					"Failed to release the terminated capture subscription `{}`.",
					theSubscriptionId, releaseException
				);
			}
		}
	}

	/**
	 * Closes an empty publisher or releases visible captures older than any remaining subscriber needs.
	 */
	public void checkSubscribersLeft() {
		// if no subscriber is left, close this publisher
		if (!closeIfNoSubscriberLeft()) {
			clearUnusedDataInRingBuffer();
		}
	}

	/**
	 * Retires this publisher if, and only if, it still has no subscriber when the decision is made.
	 *
	 * The emptiness test and the transition to closed happen under the same lock that registration holds, so a
	 * registration cannot slip in between them. Reading {@code subscribers.isEmpty()} outside that lock would
	 * not do: a registration inside {@code computeIfAbsent} is invisible to it, so the cleaner would retire a
	 * publisher that is about to have a live subscription installed in it.
	 *
	 * Nothing is cancelled here. The map was empty under the lock, so there is nothing to cancel - which is
	 * what keeps this path free of the publisher to subscription lock edge that {@link #close()} avoids by
	 * cancelling after it has let go of the lock.
	 *
	 * @return {@code true} if this publisher is retired - whether by this call or already
	 */
	private boolean closeIfNoSubscriberLeft() {
		this.lock.lock();
		try {
			if (!this.subscribers.isEmpty()) {
				return false;
			}
			if (!this.closed.compareAndSet(false, true)) {
				return true;
			}
			this.versionSubscribersCount.clear();
			if (this.lastCaptures != null) {
				this.lastCaptures.clearAll();
			}
		} finally {
			this.lock.unlock();
		}
		// notify that the publisher is closed
		this.onClose.accept(this);
		return true;
	}

	/**
	 * Processes a mutation and adds it to the ring buffer if it matches the shared predicate.
	 * This method is called for each mutation that occurs in the catalog.
	 *
	 * @param mutation the mutation to process
	 */
	public void processMutation(@Nonnull CatalogBoundMutation mutation) {
		if (this.lastCaptures == null && mutation instanceof TransactionMutation tm) {
			this.lock.lock();
			try {
				if (this.lastCaptures == null) {
					// Initialize the ring buffer with the current catalog version - the transaction being processed
					// is not visible yet, so the newest visible version is the one before it; claiming more would
					// let a fill copy captures of a version still being offered and vouch for having seen all of it
					this.lastCaptures = new ChangeCaptureRingBuffer<>(
						getCatalog().getName(),
						tm.getVersion(), 0,
						tm.getVersion() - 1,
						this.bufferSize,
						ChangeCatalogCapture.class
					);
				}
			} finally {
				this.lock.unlock();
			}
		}
		if (this.lastCaptures != null) {
			// we don't actively check for non-closed condition here to speed up the process
			// only process mutations that match our criteria
			// convert the mutation to change catalog captures (if any) and add them to the ring buffer
			mutation.toChangeCatalogCapture(this.sharedPredicate, ChangeCaptureContent.BODY)
				.forEach(it -> this.lastCaptures.offer(it));
		}
	}

	/**
	 * Forgets all mutations after the specified catalog version. This is used to clear
	 * the ring buffer and subscription statistics when a rollback or reprocessing is needed.
	 *
	 * @param catalogVersion the catalog version after which all mutations should be forgotten
	 */
	public void forgetMutationsAfter(long catalogVersion) {
		if (this.lastCaptures != null) {
			this.lastCaptures.clearAllAfter(catalogVersion);
		}
	}

	/**
	 * Subscribes to receive change catalog captures starting from the next version after the current catalog version.
	 * This is the implementation of the {@link Flow.Publisher} interface.
	 *
	 * @param subscriber the subscriber that will receive the change catalog captures
	 * @throws InstanceTerminatedException if the publisher is closed
	 */
	@Override
	public void subscribe(Subscriber<? super ChangeCatalogCapture> subscriber) {
		final long version = getCatalog().getVersion();
		// Subscribe starting from the next version after the current catalog version
		subscribe(
			subscriber,
			new WalPointerWithContent(version + 1, 0, ChangeCaptureContent.BODY)
		);
	}

	/**
	 * Undoes a registration this publisher is refusing, without signalling the subscriber.
	 *
	 * Deliberately NOT {@code unsubscribe}. That cancels the subscription, and cancelling releases it, and the
	 * release closes an {@link AutoCloseable} subscriber - which the gRPC one is, and whose {@code close()}
	 * sends the client {@code UNAVAILABLE}. Rolling back that way would end the client's stream and then hand
	 * the caller a refusal to retry on a renewed publisher, so the retry could never help: the subscriber it
	 * retried with is already finalised. The subscriber was never given this subscription, so the retraction
	 * simply takes the registration back.
	 *
	 * @param subscriptionId the identifier of the registration being withdrawn
	 * @param subscription   the subscription that was installed for it
	 */
	private void retractRegistration(
		@Nonnull UUID subscriptionId,
		@Nonnull DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription
	) {
		subscription.retract();
		if (this.subscribers.remove(subscriptionId) != null) {
			subscription.releaseAccounting(
				trackedVersion -> this.versionSubscribersCount.compute(
					trackedVersion,
					(version, count) -> count == null || count == 1 ? null : count - 1
				)
			);
		}
	}

	/**
	 * Unsubscribes a subscriber identified by the given subscription ID.
	 * If the subscription exists, it cancels the subscription, removes it
	 * from the internal subscribers map, and adjusts the corresponding
	 * version subscriber count. Returns whether the operation was successful.
	 *
	 * @param subscriptionId the unique identifier of the subscription to be unsubscribed
	 * @return {@code true} if the subscription was successfully found and unsubscribed;
	 * {@code false} if no subscription exists for the given ID
	 */
	public boolean unsubscribe(@Nonnull UUID subscriptionId) {
		// The lookup stays a `get`, and only the caller that wins the later `remove` does the accounting. This
		// method re-enters itself on the ordinary disconnect path: `cancel()` below releases the registration
		// inline, and that release calls straight back in here. The inner call removes the entry and accounts for
		// it, so a `remove` returning null in the outer one says the work is already done - decrementing a second
		// time would drop a version slot a surviving subscriber still holds. The periodic sweep and an explicit
		// cancel race in the same shape.
		//
		// It must also stay a `get` if a subscriber callback is ever invoked from inside the registering
		// `computeIfAbsent` again. It no longer is - `subscribe` publishes the entry first and only then calls
		// `DefaultChangeCaptureSubscription#activate()` - but removing a key whose mapping function is still
		// running throws IllegalStateException("Recursive update") whenever that bin holds only the reservation,
		// which for random UUID keys is nearly always (measured on JDK 17 and 21; `get` returns null in the same
		// state), and the escape would leave a pinned version with no entry for the sweep to ever find.
		final DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription = this.subscribers.get(subscriptionId);
		if (subscription != null) {
			if (!subscription.isFinished()) {
				subscription.cancel();
			}
			// Only the caller that actually removes the mapping does the accounting. `cancel()` above releases
			// inline and the release calls back into this method, so on the ordinary disconnect path the
			// re-entrant call removes the entry and accounts for it; `remove` returning null here says it
			// already did, and a second decrement would drop a version slot a surviving subscriber still holds.
			if (this.subscribers.remove(subscriptionId) != null) {
				// give back this subscription's single unit of version accounting. The subscription reports the
				// version it actually holds and locks out any fill still in flight from moving it afterwards - a
				// move landing after this decrement would take the slot of a subscriber still sitting on it, and
				// the lowest key of this map is the only thing stopping the ring buffer being trimmed past it.
				subscription.releaseAccounting(
					trackedVersion -> this.versionSubscribersCount.compute(
						trackedVersion,
						(version, count) -> count == null || count == 1 ? null : count - 1
					)
				);
				checkSubscribersLeft();
			}
			return true;
		} else {
			return false;
		}
	}

	/**
	 * Closes this publisher and cancels all active subscriptions.
	 * After closing, no new subscriptions will be accepted and any attempt to subscribe
	 * will result in a {@link InstanceTerminatedException}.
	 */
	@Override
	public void close() {
		final List<DefaultChangeCaptureSubscription<ChangeCatalogCapture>> subscriptionsToCancel;
		this.lock.lock();
		try {
			// Atomically set the closed flag to true if it was false
			if (!this.closed.compareAndSet(false, true)) {
				return;
			}
			this.versionSubscribersCount.clear();
			if (this.lastCaptures != null) {
				this.lastCaptures.clearAll();
			}
			subscriptionsToCancel = new ArrayList<>(this.subscribers.values());
		} finally {
			this.lock.unlock();
		}
		// Cancelling happens outside the lock on purpose, so closing never enters a subscription while holding
		// this lock. The order delivery lock -> publisher lock is routine: a fill takes this lock while holding its
		// subscription's delivery lock whenever it finds a zero count at the lowest version, and a release run
		// inline under that delivery lock reaches it through `unsubscribe` and `checkSubscribersLeft()` - on any
		// executor when the subscriber cancels from `onNext`, and for a terminal signal under the
		// `ImmediateExecutorService` the functional suite boots with. The reverse order is confined to a
		// registration retracting its own never-activated subscription, whose delivery lock no thread holds while
		// waiting for this one - see `trySubscribe`. A cancel loop under this lock would add a second place that
		// takes a delivery lock under it, so it stays outside.
		for (DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription : subscriptionsToCancel) {
			subscription.cancel();
		}
		// notify that the publisher is closed
		this.onClose.accept(this);
	}

	/**
	 * Indicates whether the publisher is currently closed.
	 *
	 * @return {@code true} if the publisher has been closed; {@code false} otherwise
	 */
	public boolean isClosed() {
		return this.closed.get();
	}

	/**
	 * Retrieves the total number of active subscribers currently registered in the publisher.
	 *
	 * @return the count of active subscribers
	 */
	public int getSubscribersCount() {
		return this.subscribers.size();
	}

	/**
	 * Calculates and returns the count of lagging subscribers whose tracked catalog versions
	 * are less than the effective start catalog version.
	 *
	 * The method determines the count of such lagging subscribers by summing up
	 * their counts from the version subscriber mapping where the catalog version
	 * is smaller than the effective start catalog version.
	 *
	 * @return the total count of lagging subscribers
	 */
	public int getLaggingSubscribersCount() {
		if (this.lastCaptures == null) {
			return 0;
		} else {
			final long startCatalogVersion = this.lastCaptures.getEffectiveStartCatalogVersion();
			// this method is not precise because it does not take index into the account, but is good enough and fast
			return this.versionSubscribersCount.entrySet()
				.stream()
				.takeWhile(it -> it.getKey() < startCatalogVersion)
				.mapToInt(Entry::getValue)
				.sum();
		}
	}

	/**
	 * Emits observability events related to the ring buffer statistics.
	 */
	public void emitObservabilityEvents() {
		if (this.lastCaptures != null) {
			this.lastCaptures.emitObservabilityEvents();
		}
	}

	/**
	 * Returns the current catalog reference.
	 *
	 * @return the current catalog
	 */
	@Nonnull
	Catalog getCatalog() {
		return this.currentCatalog.get();
	}

	/**
	 * Subscribes to receive change catalog captures starting from the specified WAL pointer.
	 * This method creates a new subscription with a unique ID and registers it in the subscribers map.
	 *
	 * @param subscriber    the subscriber that will receive the change catalog captures
	 * @param specification the WAL pointer and content specification indicating where to start capturing changes
	 * @throws InstanceTerminatedException if the publisher is closed
	 */
	@Nonnull
	DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscribe(
		@Nonnull Subscriber<? super ChangeCatalogCapture> subscriber,
		@Nonnull WalPointerWithContent specification
	) {
		return trySubscribe(subscriber, specification)
			.orElseThrow(() -> new InstanceTerminatedException("CDC shared publisher"));
	}

	/**
	 * Attempts to register and activate a subscriber, explicitly reporting a publisher-retirement refusal as an
	 * empty result. An exception thrown by the subscriber's own {@code onSubscribe} is propagated and can therefore
	 * never be mistaken for a pre-activation refusal.
	 *
	 * @param subscriber    the subscriber that will receive the change catalog captures
	 * @param specification the WAL pointer and content specification indicating where to start capturing changes
	 * @return the activated subscription, or an empty result when this publisher refused registration because it
	 *         was retired before activation
	 */
	@Nonnull
	Optional<DefaultChangeCaptureSubscription<ChangeCatalogCapture>> trySubscribe(
		@Nonnull Subscriber<? super ChangeCatalogCapture> subscriber,
		@Nonnull WalPointerWithContent specification
	) {
		UUID subscriberId;
		DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription;
		final AtomicBoolean created = new AtomicBoolean(false);
		final Catalog catalogBeforeInsertion = this.currentCatalog.get();
		// Registration and retirement take this publisher's lock, so one of them always sees the other. A
		// registration still inside `computeIfAbsent` is invisible to every read of the map - `isEmpty()`,
		// `size()`, `containsKey()` and the entry iterator all skip the reservation until the mapping function
		// returns (measured on JDK 17 and 21). Keeping both the active check and insertion under this lock prevents
		// the observer's cleaner from retiring the publisher between them, after which `processMutation` would never
		// reach the new subscription and a client would wait forever on a subscribe call that reported success.
		//
		// Nothing inside the mapping function calls user code or takes a subscription's delivery lock, and
		// `activate()` is deliberately left outside this block. The retraction below does take the order
		// publisher lock -> delivery lock, on the new subscription only, to clear its pending activation slot; it
		// also takes that subscription's accounting lock, which is a leaf. That closes no cycle: before activation
		// nothing holding the delivery lock enters this publisher. `consumeQueue()` and `request()` do not take it
		// until `activate()` enables delivery, which never happens for a retracted registration, and otherwise it is
		// held only to clear that slot.
		this.lock.lock();
		try {
			if (this.closed.get()) {
				return Optional.empty();
			}
			// Keep trying until we successfully create a subscription with a unique ID
			do {
				subscriberId = UUIDUtil.randomUUID();
				subscription = this.subscribers.computeIfAbsent(
					subscriberId,
					uuid -> {
						created.set(true);
						// Construct first: ArrayBlockingQueue rejects a non-positive capacity, and a constructor
						// failure must leave no version accounting behind without a map entry that can release it.
						final DefaultChangeCaptureSubscription<ChangeCatalogCapture> newSubscription =
							new DefaultChangeCaptureSubscription<>(
								uuid,
								this.subscriberBufferSize,
								specification,
								subscriber,
								this.cdcExecutor,
								this::fillBuffer,
								this.onNextConsumer,
								this::unsubscribe
							);
						// optimization - we track number of subscribers for each version
						// to know when we can safely discard older versions
						this.versionSubscribersCount.compute(
							specification.version(),
							(version, count) -> count == null ? 1 : count + 1
						);
						return newSubscription;
					}
				);
			} while (!created.get());

			// Defence-in-depth re-check retained for future changes to registration, and for the test seam that retires
			// this publisher from inside the locked registration. Taking the registration back is cheaper than holding
			// the lock across `activate()`, which calls subscriber code. `ChangeCatalogCapturePublisher#subscribe`
			// renews the publisher only for this explicit empty result.
			if (this.closed.get()) {
				retractRegistration(subscriberId, subscription);
				return Optional.empty();
			}
		} finally {
			this.lock.unlock();
		}

		// Hand the subscription to the subscriber only now that its entry is published - see
		// DefaultChangeCaptureSubscription#activate(). Calling `onSubscribe` from the constructor ran subscriber
		// code inside the `computeIfAbsent` above, so a throw escaped it with the version slot already
		// incremented and no entry installed for the periodic sweep to ever find. Rolling back through
		// `unsubscribe` keeps one implementation of that bookkeeping rather than a second copy here.
		try {
			subscription.activate();
		} catch (Throwable activationException) {
			try {
				unsubscribe(subscriberId);
			} catch (Throwable rollbackException) {
				activationException.addSuppressed(rollbackException);
			}
			throw activationException;
		}

		final Catalog catalogAfterInsertion = this.currentCatalog.get();
		if (catalogBeforeInsertion.getVersion() != catalogAfterInsertion.getVersion()) {
			// if the catalog changed during the subscription creation, notify the subscriber to pull new data
			subscription.notifySubscriber();
		}

		return Optional.of(subscription);
	}

	/**
	 * Reads change catalog captures from the Write-Ahead Log (WAL) starting from the specified WAL pointer.
	 * This method is called when the requested changes are no longer available in the ring buffer.
	 *
	 * The read either delivers everything the subscriber is owed or fails - it never ends quietly short of it:
	 *
	 * - it is bounded by the newest version that is both published and written to the WAL, and names that version
	 *   to the WAL reader, which then reports any failure to reach it instead of ending the stream early - a lagging
	 *   subscriber once re-read the same unreadable transaction forever without anyone being told
	 * - a position the WAL retention has already removed is reported as
	 *   {@link ChangeCaptureResumePositionInvalidException} with reason
	 *   {@link ChangeCaptureResumePositionInvalidException.Reason#OUTSIDE_RETENTION} (a
	 *   {@link TemporalDataNotAvailableException}): the subscriber cannot be served any more, and pretending
	 *   otherwise would starve it of every later capture as well
	 * - a position older than a WAL that never lost a file is served from its first transaction: the versions below
	 *   it were never transactions (they belong to the warm-up phase), so nothing is skipped
	 *
	 * @param walPointer            the WAL pointer indicating where to start reading from
	 * @param changeCatalogCaptures the queue to fill with change catalog captures
	 * @return the last capture added to the queue and the newest version the read examined in full
	 * @throws InstanceTerminatedException       if the publisher is closed
	 * @throws ChangeCaptureResumePositionInvalidException if the WAL retention has removed the position
	 */
	@Nonnull
	WalReadResult<ChangeCatalogCapture> readWal(
		@Nonnull WalPointer walPointer,
		@Nonnull Queue<ChangeCatalogCapture> changeCatalogCaptures
	) {
		assertActive();
		final Catalog catalog = getCatalog();
		// a version is owed once it is published and readable once it is written to the WAL, so the read is bounded by
		// both. The WAL's last written version covers the whole log rather than its active file, which holds nothing
		// right after a rotation - and indefinitely after a crash before the first append to it
		final long readUpToVersion = Math.min(catalog.getVersion(), catalog.getLastCatalogVersionInMutationStream());
		if (walPointer.version() > readUpToVersion) {
			return new WalReadResult<>(null, readUpToVersion);
		}
		final RetentionFailureFactory retentionFailureFactory = (position, firstReplayableVersion, cause) ->
			createRetentionFailure(catalog, position, firstReplayableVersion, cause);
		WalReadResult.assertPositionRetained(
			walPointer, catalog.getFirstReplayableCatalogVersion(), retentionFailureFactory
		);
		// we must not use the shared predicate, because this method is called from subscriber thread
		// and the shared predicate is not thread-safe
		final MutationPredicate localPredicate = this.criteria.createPredicate(
			this.catalogId, walPointer.version(), walPointer.index()
		);
		try (
			// the version named here is published, so it is in the WAL - failing to reach it is damage, not the
			// end of the data
			final Stream<CatalogBoundMutation> committedMutationStream = catalog.getCommittedLiveMutationStream(
				walPointer.version(), readUpToVersion, VersionSource.INTERNAL
			)
		) {
			// Track the last capture that was successfully added to the queue
			final AtomicReference<Optional<ChangeCatalogCapture>> lastCapture = new AtomicReference<>(Optional.empty());

			// Process the mutation stream and count the number of events sent
			final long sentEvents = committedMutationStream
				// Stop processing when the queue is full
				.takeWhile(
					// Convert each mutation to change catalog captures
					// We read mutation always with the body, the body is stripped at subscription if not needed
					mutation -> mutation.toChangeCatalogCapture(localPredicate, ChangeCaptureContent.BODY)
						// Skip captures that are before the requested WAL pointer
						.filter(cdc -> cdc.version() > walPointer.version() || (cdc.version() == walPointer.version() && cdc.index() >= walPointer.index()))
						.map(ccc -> {
							// Try to add the capture to the queue
							final boolean submitted = changeCatalogCaptures.offer(ccc);
							if (submitted) {
								// If successful, update the last capture reference
								lastCapture.set(Optional.of(ccc));
							}
							return submitted;
						})
						// Continue only if all captures were successfully added to the queue
						.reduce(Boolean::logicalAnd)
						.orElse(true)
				)
				.count();

			// Log debug information about the read operation
			final Optional<ChangeCatalogCapture> changeCatalogCapture = lastCapture.get();
			if (log.isDebugEnabled() && changeCatalogCapture.isPresent()) {
				log.debug(
					"Read {} CDC events from catalog {} since the catalog version {}/{}, until {}/{}.",
					sentEvents,
					catalog.getName(),
					walPointer.version(),
					walPointer.index(),
					changeCatalogCapture.get().version(),
					changeCatalogCapture.get().index()
				);
			} else if (log.isDebugEnabled()) {
				log.debug(
					"Read no new CDC events from catalog {} since the catalog version {}/{}, until end of visible catalog version {}.",
					catalog.getName(),
					walPointer.version(),
					walPointer.index(),
					readUpToVersion
				);
			}
			return new WalReadResult<>(changeCatalogCapture.orElse(null), readUpToVersion);
		} catch (RuntimeException ex) {
			// the retention may have removed the position between the check above and the read - report that as
			// what it is rather than as the WAL damage the reader had to assume
			throw WalReadResult.classifyReadFailure(
				ex, walPointer, catalog::getFirstReplayableCatalogVersion, retentionFailureFactory
			);
		}
	}

	/**
	 * Creates the exception reporting a subscriber position the WAL retention has removed. A catalog subscriber is
	 * told which incarnation it was served from and how far it has fallen behind, so that it can tell this apart
	 * from the other reasons its resume position may be refused for and knows what to subscribe to next.
	 *
	 * @param catalog                the catalog the subscriber was read for
	 * @param position               the position the subscriber had to continue from
	 * @param firstReplayableVersion the first version the WAL can still replay
	 * @param cause                  the failure of the read that ran into the removed position, if there was one
	 * @return the exception to throw
	 */
	@Nonnull
	private ChangeCaptureResumePositionInvalidException createRetentionFailure(
		@Nonnull Catalog catalog,
		@Nonnull WalPointer position,
		long firstReplayableVersion,
		@Nullable Throwable cause
	) {
		return cause == null ?
			new ChangeCaptureResumePositionInvalidException(
				Reason.OUTSIDE_RETENTION, this.catalogId, catalog.getVersion(), firstReplayableVersion,
				null, position.version(), position.index()
			) :
			new ChangeCaptureResumePositionInvalidException(
				Reason.OUTSIDE_RETENTION, this.catalogId, catalog.getVersion(), firstReplayableVersion,
				null, position.version(), position.index(), cause
			);
	}

	/**
	 * Asserts that the publisher is active (not closed).
	 *
	 * @throws InstanceTerminatedException if the publisher is closed
	 */
	void assertActive() {
		Assert.isTrue(
			!this.closed.get(),
			() -> new InstanceTerminatedException("CDC shared publisher")
		);
	}

	/**
	 * Sweeps zero counts behind the ring while keeping the counts that report lagging WAL readers.
	 * Releases visible captures before the first version with a positive count, skipping stale zero counts.
	 * If there is no tracked version, the cleaner leaves the ring buffer in place.
	 */
	private void clearUnusedDataInRingBuffer() {
		this.lock.lock();
		try {
			if (this.lastCaptures == null) {
				return;
			}
			final long lowestAvailableVersion = this.lastCaptures.getEffectiveStartCatalogVersion();
			for (final Long version : this.versionSubscribersCount.headMap(lowestAvailableVersion).keySet()) {
				this.versionSubscribersCount.remove(version, 0);
			}
			for (final Entry<Long, Integer> entry : this.versionSubscribersCount.entrySet()) {
				if (entry.getValue() <= 0) {
					continue;
				}
				// Captures can already be in the buffer before their version is visible.
				final long firstUnpublishedVersion = this.lastCaptures.getEffectiveLastCatalogVersion() + 1L;
				final long trimBeforeVersion = Math.min(entry.getKey(), firstUnpublishedVersion);
				if (trimBeforeVersion > lowestAvailableVersion) {
					this.lastCaptures.clearAllUntil(trimBeforeVersion);
				}
				break;
			}
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Removes the lowest version's count if it is still zero, then trims the ring buffer up to the next version that
	 * has a count or the first unpublished version, whichever is lower.
	 *
	 * @param firstEntry the lowest entry of {@link #versionSubscribersCount} as a fill read it without the lock, with
	 *                   a zero count
	 */
	private void releaseStaleFirstVersion(@Nonnull Entry<Long, Integer> firstEntry) {
		// A registration installs its count under this lock, so it cannot land between choosing the boundary
		// and trimming up to it. The calling fill holds the subscription's delivery lock, so this takes the order
		// delivery lock -> publisher lock, as a release run inline through `unsubscribe` and `checkSubscribersLeft()`
		// already does; the reverse order is confined to a registration retracting its never-activated
		// subscription, see `trySubscribe`. Moves stay outside the lock and can raise this count again, hence the
		// expected-zero removal.
		this.lock.lock();
		try {
			if (this.versionSubscribersCount.remove(firstEntry.getKey(), 0) && this.lastCaptures != null) {
				final Entry<Long, Integer> nextEntry = this.versionSubscribersCount.firstEntry();
				// Captures can already be in the buffer before their version is visible.
				final long firstUnpublishedVersion = this.lastCaptures.getEffectiveLastCatalogVersion() + 1L;
				final long trimBeforeVersion = nextEntry == null ?
					firstUnpublishedVersion : Math.min(nextEntry.getKey(), firstUnpublishedVersion);
				if (trimBeforeVersion > this.lastCaptures.getEffectiveStartCatalogVersion()) {
					this.lastCaptures.clearAllUntil(trimBeforeVersion);
				}
			}
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Fills the subscriber's buffer with change catalog captures starting from the specified WAL pointer.
	 * This method is called by the subscription when it needs more data.
	 *
	 * It first tries to get data from the in-memory ring buffer for efficiency, and falls back to
	 * reading from the WAL if the requested data is no longer in the buffer.
	 *
	 * After updating the subscription's tracked version, the fill removes a zero count it finds at the lowest version
	 * and trims the ring buffer up to the next counted version, never past the first unpublished one - see
	 * {@link #releaseStaleFirstVersion(Entry)}. The publisher lock is taken only when that count reads zero.
	 *
	 * @param walPointer            the WAL pointer indicating where to start filling from
	 * @param subscription          the subscription whose queue is filled and whose tracked version moves
	 * @param changeCatalogCaptures the queue to fill with change catalog captures
	 */
	private void fillBuffer(
		@Nonnull WalPointer walPointer,
		@Nonnull DefaultChangeCaptureSubscription<ChangeCatalogCapture> subscription,
		@Nonnull Queue<ChangeCatalogCapture> changeCatalogCaptures
	) {
		Optional<ChangeCatalogCapture> lastCapture;
		// the newest version whose every capture this fill examined, provided it was not cut short by a full queue
		long examinedThroughVersion;

		// Check if the requested version is older than what we have in the ring buffer
		if (this.lastCaptures == null || walPointer.version() < this.lastCaptures.getEffectiveStartCatalogVersion()) {
			// If so, we need to read the WAL from the disk and process manually
			final WalReadResult<ChangeCatalogCapture> walRead = readWal(walPointer, changeCatalogCaptures);
			lastCapture = Optional.ofNullable(walRead.lastCapture());
			examinedThroughVersion = walRead.examinedThroughVersion();
		} else {
			try {
				// read before the copy - the copy then reaches at least this far, because the captures of a version
				// are offered before the version becomes visible
				examinedThroughVersion = this.lastCaptures.getEffectiveLastCatalogVersion();
				// Try to copy data from the ring buffer in synchronized block for efficiency
				lastCapture = this.lastCaptures.copyTo(walPointer, changeCatalogCaptures);
			} catch (OutsideScopeException e) {
				// We detected that we're outside the ring buffer in the locked scope
				// This can happen if the buffer was updated between our check and the actual copy
				final WalReadResult<ChangeCatalogCapture> walRead = readWal(walPointer, changeCatalogCaptures);
				lastCapture = Optional.ofNullable(walRead.lastCapture());
				examinedThroughVersion = walRead.examinedThroughVersion();
			}
		}

		// a fill that left room in the queue ran out of captures, not of space, so it examined every version up to
		// the bound and queued each match - the subscription may continue after it even if nothing matched
		if (examinedThroughVersion >= walPointer.version() && subscription.hasQueueCapacity()) {
			subscription.markExaminedThrough(examinedThroughVersion);
			subscription.setTrackedVersion(examinedThroughVersion + 1, this::moveTrackedVersionsInCache);
		} else {
			// Update the subscriber count for the new version that the subscriber is now at
			lastCapture.ifPresentOrElse(
				capture -> subscription.setTrackedVersion(
					capture.version(),
					this::moveTrackedVersionsInCache
				),
				() -> {
					// nothing was copied because the fill started past the newest version it could examine - the
					// subscriber continues from that position, so its version is the oldest one the subscriber still
					// needs, and the ring buffer must not be trimmed past it before its captures are offered
					subscription.setTrackedVersion(
						walPointer.version(),
						this::moveTrackedVersionsInCache
					);
				}
			);
		}

		final Entry<Long, Integer> firstEntry = this.versionSubscribersCount.firstEntry();
		if (firstEntry != null && firstEntry.getValue() == 0) {
			releaseStaleFirstVersion(firstEntry);
		}
	}

	/**
	 * Moves the subscriber count forward, leaving a zero count for cleanup if this was the last subscriber
	 * at the previous version.
	 *
	 * @param previousVersion the catalog version from which a subscriber is moving; must be a positive long value
	 * @param nextVersion     the catalog version to which a subscriber is moving; must be a positive long value
	 */
	private void moveTrackedVersionsInCache(long previousVersion, long nextVersion) {
		// Publish the new count first so the cleaner's ascending scan can follow a subscriber moving forward.
		this.versionSubscribersCount.compute(
			nextVersion,
			(version, count) -> count == null ? 1 : count + 1
		);
		this.versionSubscribersCount.compute(
			previousVersion,
			(version, count) -> count == null ? null : count - 1
		);
	}

}
