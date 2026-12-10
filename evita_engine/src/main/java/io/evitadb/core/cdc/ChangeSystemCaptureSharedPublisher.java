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


import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.mutation.MutationPredicateContext;
import io.evitadb.api.requestResponse.mutation.StreamDirection;
import io.evitadb.core.Evita;
import io.evitadb.core.buffer.RingBuffer.OutsideScopeException;
import io.evitadb.core.cdc.WalReadResult.RetentionFailureFactory;
import io.evitadb.core.cdc.predicate.MutationPredicateFactory;
import io.evitadb.core.cdc.predicate.MutationPredicateFactory.TruePredicate;
import io.evitadb.core.cdc.predicate.VersionAndIndexPredicate;
import io.evitadb.core.metric.event.cdc.ChangeSystemCaptureStatisticsEvent;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.UUIDUtil;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.AbstractQueue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * A shared Change Data Capture (CDC) publisher for system events using the reactive streams
 * {@link Flow.Publisher} interface.
 *
 * The publisher keeps recent engine mutations in a ring buffer and reads the write-ahead log (WAL)
 * when the requested captures have left the buffer. The cleaner uses per-version subscriber counts to
 * release visible captures older than the lowest engine version any subscriber still tracks. A fill trims too:
 * when it finds a zero count at the lowest version, it drops that count and releases the visible captures before
 * the next counted version.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public class ChangeSystemCaptureSharedPublisher implements Flow.Publisher<ChangeSystemCapture>, AutoCloseable {
	/**
	 * The evita instance that this publisher is associated with. It provides access to the engine mutations.
	 */
	private final Evita evita;

	/**
	 * Observability statistics event.
	 */
	private final ChangeSystemCaptureStatisticsEvent statisticsEvent = new ChangeSystemCaptureStatisticsEvent();

	/**
	 * Flag indicating whether this publisher has been closed. Once closed, no new subscriptions
	 * will be accepted and existing ones will be cancelled.
	 */
	private final AtomicBoolean closed = new AtomicBoolean(false);

	/**
	 * Serializes registration with publisher retirement and the ring-buffer trims - the cleaner's and the one at the
	 * end of a fill.
	 */
	private final ReentrantLock lock = new ReentrantLock();

	/**
	 * Executor service for handling CDC operations asynchronously. Used to process
	 * change catalog captures and deliver them to subscribers.
	 */
	private final ExecutorService cdcExecutor;

	/**
	 * Current engine version this publisher is tracking.
	 */
	private final AtomicLong version;

	/**
	 * Consumer that updates statistics of captures sent to the subscriber.
	 */
	@Nonnull private final Consumer<ChangeSystemCapture> onNextConsumer;

	/**
	 * Map of active subscriptions, keyed by their unique identifier. This allows
	 * efficient lookup and management of subscriptions.
	 */
	private final Map<UUID, DefaultChangeCaptureSubscription<ChangeSystemCapture>> subscribers = CollectionUtils.createConcurrentHashMap(64);

	/**
	 * Ring buffer that stores recent change catalog captures in memory for efficient access.
	 * When the buffer is full, older entries are evicted.
	 */
	private final ChangeCaptureRingBuffer<ChangeSystemCapture> lastCaptures;

	/**
	 * The maximum number of change catalog captures that can be buffered for each subscriber.
	 * This helps prevent memory issues when subscribers process data slowly.
	 */
	private final int subscriberBufferSize;

	/**
	 * Predicate applied to engine mutations as they are admitted into the ring buffer. The shared
	 * publisher is — as the name implies — shared across all subscribers, so this predicate must
	 * remain "match anything any subscriber might want" (i.e. permit-all). Per-subscriber filtering
	 * (engine vs host area gating, version/index gating) happens downstream when the
	 * ring-buffer contents are fanned out to each subscriber.
	 *
	 * Not thread-safe — accessed only from the engine thread that owns `processMutation`.
	 */
	private final MutationPredicate sharedPredicate;

	/**
	 * Map tracking the number of subscribers for each catalog version. This allows
	 * efficient cleanup of data that is no longer needed by any subscriber - i.e. lowering memory usage.
	 */
	private final ConcurrentSkipListMap<Long, Integer> versionSubscribersCount = new ConcurrentSkipListMap<>();

	/**
	 * Per-subscription host-event filter. Populated at subscribe time from
	 * {@link MutationPredicateFactory#createHostEventPredicate(ChangeSystemCaptureRequest)} and
	 * consulted by {@link #processHostEvent(HostSystemEvent)} to decide which subscribers should
	 * receive a given {@link HostSystemEvent}. Subscribers that did not opt into the
	 * `HOST` area receive a constant `false` predicate and never see host events.
	 *
	 * Kept as a separate map — instead of adding system-stream-specific fields to the generic
	 * {@link DefaultChangeCaptureSubscription} — so the subscription class stays usable for the
	 * catalog stream too.
	 */
	private final Map<UUID, Predicate<HostSystemEvent>> hostEventFilters =
		CollectionUtils.createConcurrentHashMap(64);

	/**
	 * Per-subscription engine-mutation filter. Captures pulled from the ring buffer (which itself
	 * permits all engine mutations, see {@link #sharedPredicate}) are dropped on the way to a
	 * specific subscriber when this filter rejects them — for example, a HOST-only
	 * subscriber should not see engine mutations.
	 *
	 * Implemented as a separate map for the same reason as {@link #hostEventFilters}: keep the
	 * generic {@link DefaultChangeCaptureSubscription} agnostic to system-stream semantics.
	 */
	private final Map<UUID, Predicate<ChangeSystemCapture>> mutationFilters =
		CollectionUtils.createConcurrentHashMap(64);

	/**
	 * Constructs a new shared publisher for change catalog captures.
	 *
	 * @param evita 			  the evita instance that this publisher is associated with
	 * @param cdcExecutor          the executor service for handling CDC operations asynchronously
	 * @param bufferSize           the size of the ring buffer for storing recent changes, at least 2
	 * @param subscriberBufferSize the size of the buffer for each subscriber
	 */
	public ChangeSystemCaptureSharedPublisher(
		@Nonnull Evita evita,
		@Nonnull ExecutorService cdcExecutor,
		int bufferSize,
		int subscriberBufferSize,
		@Nonnull Consumer<ChangeSystemCapture> onNextConsumer
	) {
		this.evita = evita;
		this.cdcExecutor = cdcExecutor;
		final long engineVersion = evita.getEngineState().version();
		this.version = new AtomicLong(engineVersion);
		this.onNextConsumer = onNextConsumer;
		// Initialize the ring buffer with the current catalog version
		this.lastCaptures = new ChangeCaptureRingBuffer<>(
			null,
			// we need to use current catalog version plus one, because the current catalog version mutations will not
			// be in memory, but only in the WAL, this version will enforce reading them from WAL
			engineVersion + 1L, 0,
			engineVersion, bufferSize,
			ChangeSystemCapture.class
		);
		this.subscriberBufferSize = subscriberBufferSize;
		// Create a shared predicate that will be used to filter mutations
		this.sharedPredicate = new TruePredicate(new MutationPredicateContext(StreamDirection.FORWARD));
	}

	/**
	 * Notifies the publisher that the provided catalog is now present in the live view.
	 * Updates the currently active catalog, notifies all active subscriptions about the new catalog,
	 * and manages cleanup of expired data in the ring buffer and subscription statistics.
	 * If there are no active subscribers remaining, the publisher is closed.
	 *
	 * @param version the version now present in the live view
	 */
	public void notifyVersionPresentInLiveView(long version) {
		this.version.set(version);
		// we don't actively check for non-closed condition here to speed up the process
		this.lastCaptures.setEffectiveLastCatalogVersion(version);
		// notify all subscriptions that the catalog is now present in the live view
		// each active subscription is notified to pull new data asynchronously from this instance
		wakeIdleSubscribers();
	}

	/**
	 * Retrieves the current version of the catalog tracked by the publisher.
	 *
	 * @return the current catalog version as a long value
	 */
	public long getVersion() {
		return this.version.get();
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
		for (final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription : this.subscribers.values()) {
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
		for (Entry<UUID, DefaultChangeCaptureSubscription<ChangeSystemCapture>> entry : this.subscribers.entrySet()) {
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
	 * Releases visible captures older than any remaining subscriber needs.
	 *
	 * Deliberately does NOT retire the publisher when the last subscriber leaves, which is where this differs
	 * from its catalog counterpart. This one is a singleton: {@link SystemChangeObserver} builds it once in its
	 * constructor, {@link ChangeSystemCapturePublisher} holds it in a plain final field with no renewal path -
	 * unlike {@code ChangeCatalogCapturePublisher#getSharedPublisher()}, which re-creates a closed one - and
	 * {@link #subscribe} throws {@link InstanceTerminatedException} once it is closed. Retiring it here would
	 * therefore make every later system capture subscription fail for the lifetime of the process, and the only
	 * thing that has been hiding that is the engine's own boot-time subscriber keeping the map non-empty. Its
	 * lifetime belongs to the observer, which closes it in its own {@code close()}.
	 */
	public void checkSubscribersLeft() {
		clearUnusedDataInRingBuffer();
	}

	/**
	 * Processes a mutation and adds it to the ring buffer if it matches the shared predicate.
	 * This method is called for each mutation that occurs in the catalog.
	 *
	 * @param mutation the mutation to process
	 */
	public void processMutation(@Nonnull EngineMutation<?> mutation) {
		// we don't actively check for non-closed condition here to speed up the process
		// only process mutations that match our criteria
		// convert the mutation to change catalog captures (if any) and add them to the ring buffer
		mutation.toChangeSystemCapture(this.sharedPredicate, ChangeCaptureContent.BODY)
			.forEach(this.lastCaptures::offer);
	}

	/**
	 * Dispatches a host event directly to opted-in subscribers, bypassing the
	 * recent-events ring buffer entirely. Host events are transient and live-tail-only — they are
	 * emitted once, delivered to currently-attached subscribers that requested
	 * {@link io.evitadb.api.requestResponse.cdc.SystemCaptureArea#HOST}, and are NOT
	 * persisted for replay through `sinceVersion`.
	 *
	 * The event is wrapped into a {@link ChangeSystemCapture} via
	 * {@link ChangeSystemCapture#hostEventCapture} using a fresh {@link MutationPredicateContext}
	 * seeded with the current engine snapshot version. The capture's `version` therefore reflects
	 * the most recent engine mutation observed by this host at emission time — for correlation
	 * only; this method does NOT advance the engine version counter and does NOT push the capture
	 * through the per-subscriber WAL pointer / version tracking machinery.
	 *
	 * Subscribers that did not opt into the HOST area are skipped via the
	 * {@link #hostEventFilters} map populated at subscribe time.
	 *
	 * @param event the host event to dispatch; never `null`
	 */
	public void processHostEvent(@Nonnull HostSystemEvent event) {
		// no active-check here — match the speed-first contract of processMutation
		if (this.subscribers.isEmpty()) {
			// fast path — no one to dispatch to
			return;
		}

		// Snapshot the engine version with a fresh index 0 and now-timestamp; host events do not
		// advance the version counter. The capture's version is therefore the most recent engine
		// mutation observed by this host at emission time — for correlation only.
		final MutationPredicateContext context = new MutationPredicateContext(StreamDirection.FORWARD);
		final long engineVersion = this.version.get();
		context.setVersion(engineVersion, 0, OffsetDateTime.now());
		final ChangeSystemCapture capture = ChangeSystemCapture.hostEventCapture(context, event);

		for (final Map.Entry<UUID, DefaultChangeCaptureSubscription<ChangeSystemCapture>> entry : this.subscribers.entrySet()) {
			final UUID uuid = entry.getKey();
			final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription = entry.getValue();
			if (subscription.isFinished()) {
				continue;
			}
			final Predicate<HostSystemEvent> filter = this.hostEventFilters.get(uuid);
			// Subscribers without an explicit filter (defensive — should not normally happen) are
			// treated as engine-only per the divergence rule documented on SystemCaptureArea.
			if (filter == null || !filter.test(event)) {
				continue;
			}
			// Deliver on `cdcExecutor` so the engine thread does not contend for the per-subscription
			// lock that a synchronous `deliverImmediate` would take. This does not order the event
			// with engine mutations: a `consumeQueue` drain can deliver mutations applied after this
			// event before this task runs, and the executor may run tasks on several threads, so host
			// events may also overtake each other.
			try {
				this.cdcExecutor.submit(() -> {
					try {
						subscription.deliverImmediate(capture);
					} catch (Throwable t) {
						log.error("Failed to deliver host event to subscriber {}", uuid, t);
					}
				});
			} catch (Throwable submitFailure) {
				// Submission failure (e.g. executor saturated / shutting down) — best-effort fall
				// back to synchronous delivery on the engine thread so a saturated executor does
				// not silently drop the host event. A subscription still inside onSubscribe only
				// retains the event and returns, but an activated subscription may make this engine
				// thread wait behind or invoke subscriber onNext code.
				log.warn(
					"cdcExecutor rejected host-event delivery task for subscriber {} — falling " +
						"back to synchronous deliverImmediate.",
					uuid, submitFailure
				);
				try {
					subscription.deliverImmediate(capture);
				} catch (Throwable t) {
					log.error("Failed to deliver host event to subscriber {}", uuid, t);
				}
			}
		}
	}

	/**
	 * Forgets all mutations after the specified catalog version. This is used to clear
	 * the ring buffer and subscription statistics when a rollback or reprocessing is needed.
	 *
	 * @param version the catalog version after which all mutations should be forgotten
	 */
	public void forgetMutationsAfter(long version) {
		this.lastCaptures.clearAllAfter(version);
	}

	/**
	 * Subscribes to receive change catalog captures starting from the next version after the current catalog version.
	 * This is the implementation of the {@link Flow.Publisher} interface.
	 *
	 * Such anonymous subscriptions never opt into host events — they fall under the default
	 * engine-only divergence (see {@link io.evitadb.api.requestResponse.cdc.SystemCaptureArea}).
	 *
	 * @param subscriber the subscriber that will receive the change catalog captures
	 * @throws InstanceTerminatedException if the publisher is closed
	 */
	@Override
	public void subscribe(Subscriber<? super ChangeSystemCapture> subscriber) {
		final long version = this.version.get();
		// Subscribe starting from the next version after the current catalog version.
		// Anonymous subscriptions follow the engine-only default — they never opt into host
		// events and never reject engine mutations (mirrors the legacy default-criteria flow).
		subscribe(
			subscriber,
			new WalPointerWithContent(version + 1, 0, ChangeCaptureContent.BODY),
			event -> false,
			capture -> true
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
	 * simply takes the registration back. Both per-subscriber filters go with it.
	 *
	 * @param subscriptionId the identifier of the registration being withdrawn
	 * @param subscription   the subscription that was installed for it
	 */
	private void retractRegistration(
		@Nonnull UUID subscriptionId,
		@Nonnull DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription
	) {
		subscription.retract();
		if (this.subscribers.remove(subscriptionId) != null) {
			this.hostEventFilters.remove(subscriptionId);
			this.mutationFilters.remove(subscriptionId);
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
		final DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription = this.subscribers.get(subscriptionId);
		if (subscription != null) {
			subscription.cancel();
			// Only the caller that actually removes the mapping does the accounting. `cancel()` above releases
			// inline and the release calls back into this method, so on the ordinary disconnect path the
			// re-entrant call removes the entry and accounts for it; `remove` returning null here says it
			// already did, and a second decrement would drop a version slot a surviving subscriber still holds.
			if (this.subscribers.remove(subscriptionId) != null) {
				// drop the per-subscriber filters — no further dispatch should happen
				this.hostEventFilters.remove(subscriptionId);
				this.mutationFilters.remove(subscriptionId);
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
		final List<DefaultChangeCaptureSubscription<ChangeSystemCapture>> subscriptionsToCancel;
		this.lock.lock();
		try {
			// Atomically set closed flag to true if it was false
			if (!this.closed.compareAndSet(false, true)) {
				return;
			}
			this.versionSubscribersCount.clear();
			this.hostEventFilters.clear();
			this.mutationFilters.clear();
			this.lastCaptures.clearAll();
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
		// waiting for this one - see `subscribe`. A cancel loop under this lock would add a second place that
		// takes a delivery lock under it, so it stays outside.
		for (DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription : subscriptionsToCancel) {
			subscription.cancel();
		}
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
		final long startCatalogVersion = this.lastCaptures.getEffectiveStartCatalogVersion();
		// this method is not precise because it does not take index into the account, but is good enough and fast
		return this.versionSubscribersCount.entrySet()
			.stream()
			.takeWhile(it -> it.getKey() < startCatalogVersion)
			.mapToInt(Entry::getValue)
			.sum();
	}

	/**
	 * Emits statistics related to change capture events if the current statistics event
	 * meets the criteria to commit. It includes the number of subscribers, lagging
	 * subscribers, and the total events sent.
	 *
	 * @param sentEvents the number of events that have been sent since the last statistics emission
	 */
	public void emitChangeCaptureStatistics(long sentEvents) {
		if (this.statisticsEvent.shouldCommit()) {
			this.statisticsEvent.emitEvent(
				getSubscribersCount(),
				getLaggingSubscribersCount(),
				sentEvents
			);
		}
		this.lastCaptures.emitObservabilityEvents();
	}

	/**
	 * Subscribes to receive change catalog captures starting from the specified WAL pointer.
	 * This method creates a new subscription with a unique ID and registers it in the subscribers map.
	 *
	 * @param subscriber        the subscriber that will receive the change catalog captures
	 * @param specification     the WAL pointer and content specification indicating where to start
	 *                          capturing changes
	 * @param hostEventFilter   the per-subscriber predicate deciding whether a given
	 *                          {@link HostSystemEvent} should be delivered to this subscriber.
	 *                          Built from the request's criteria — see
	 *                          {@link MutationPredicateFactory#createHostEventPredicate}.
	 * @param mutationFilter    the per-subscriber predicate applied to engine-mutation captures
	 *                          pulled from the ring buffer; rejected captures are dropped before
	 *                          being offered to the subscriber's queue. Used to honor an
	 *                          HOST-only criteria selection (where no engine mutation
	 *                          should land at the subscriber).
	 * @throws InstanceTerminatedException if the publisher is closed
	 */
	@Nonnull
	DefaultChangeCaptureSubscription<ChangeSystemCapture> subscribe(
		@Nonnull Subscriber<? super ChangeSystemCapture> subscriber,
		@Nonnull WalPointerWithContent specification,
		@Nonnull Predicate<HostSystemEvent> hostEventFilter,
		@Nonnull Predicate<ChangeSystemCapture> mutationFilter
	) {
		assertActive();
		UUID subscriberId;
		DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription;
		final AtomicBoolean created = new AtomicBoolean(false);
		// Registration and retirement take this publisher's lock, so one of them always sees the other. A
		// registration still inside `computeIfAbsent` is invisible to every read of the map - `isEmpty()`,
		// `size()`, `containsKey()` and the entry iterator all skip the reservation until the mapping function
		// returns (measured on JDK 17 and 21) - so without this the observer's cleaner could retire the publisher
		// between `assertActive()` above and the insertion below, after which `processMutation` never reaches the
		// new subscription and a client waits forever on a subscribe call that reported success.
		//
		// Nothing inside the mapping function calls user code or takes a subscription's delivery lock, and
		// `activate()` is deliberately left outside this block. The retraction below does take the order
		// publisher lock -> delivery lock, on the new subscription only, to drop a host capture parked for its
		// activation; it also takes that subscription's accounting lock, which is a leaf. That closes no cycle:
		// before activation nothing holding the delivery lock enters this publisher. `consumeQueue()` and
		// `request()` do not take it until `activate()` enables delivery, which never happens for a retracted
		// registration, and otherwise it is held only to park such a capture (`deliverImmediate`) or drop it.
		this.lock.lock();
		try {
			// Keep trying until we successfully create a subscription with a unique ID
			do {
				subscriberId = UUIDUtil.randomUUID();
				final UUID candidateId = subscriberId;
				subscription = this.subscribers.computeIfAbsent(
					subscriberId,
					uuid -> {
						created.set(true);
						// Construct first: ArrayBlockingQueue rejects a non-positive capacity, and a constructor
						// failure must leave no version accounting or filters without a map entry to release them.
						final DefaultChangeCaptureSubscription<ChangeSystemCapture> newSubscription =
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
						// optimization - we track the number of subscribers for each version
						// to know when we can safely discard older versions
						this.versionSubscribersCount.compute(
							specification.version(),
							(version, count) -> count == null ? 1 : count + 1
						);
						// register the per-subscriber filters so dispatch / fanout can honor them
						this.hostEventFilters.put(candidateId, hostEventFilter);
						this.mutationFilters.put(candidateId, mutationFilter);
						return newSubscription;
					}
				);
			} while (!created.get());

			// Re-check under the same lock. The cleaner can have retired this publisher between the
			// `assertActive()` above and this point; taking the registration back is cheaper than holding the
			// lock across `activate()`, which calls subscriber code. This one is a singleton that only the observer
			// closes, at shutdown, so the throw is terminal by design - there is nothing to renew.
			if (this.closed.get()) {
				retractRegistration(subscriberId, subscription);
				throw new InstanceTerminatedException("CDC shared publisher");
			}
		} finally {
			this.lock.unlock();
		}

		// Hand the subscription to the subscriber only now that its entry is published - see
		// DefaultChangeCaptureSubscription#activate(). Calling `onSubscribe` from the constructor ran subscriber
		// code inside the `computeIfAbsent` above, so a throw escaped it with the version slot already
		// incremented and both per-subscriber filters installed, yet no entry installed for the periodic sweep
		// to ever find. Rolling back through `unsubscribe` keeps one implementation of that bookkeeping rather
		// than a second copy here, and closing the subscriber's transport is right when `onSubscribe` threw.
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

		return subscription;
	}

	/**
	 * Reads change system captures from the engine Write-Ahead Log (WAL) starting from the specified WAL pointer.
	 * This method is called when the requested changes are no longer available in the ring buffer.
	 *
	 * The read either delivers everything the subscriber is owed or fails - it never ends quietly short of it:
	 *
	 * - it is bounded by the newest version that is both published and written to the WAL, and names that version
	 *   to the WAL reader, which then reports any failure to reach it instead of ending the stream early
	 * - a position the WAL retention has already removed is reported as
	 *   {@link TemporalDataNotAvailableException} - the subscriber cannot be served any more, and pretending
	 *   otherwise would starve it of every later capture as well
	 * - a position older than a WAL that never lost a file is served from its first transaction, because nothing
	 *   below it was ever a transaction
	 *
	 * @param walPointer            the WAL pointer indicating where to start reading from
	 * @param changeCatalogCaptures the queue to fill with change system captures
	 * @return the last capture offered to the queue and the newest version the read examined in full
	 * @throws InstanceTerminatedException       if the publisher is closed
	 * @throws TemporalDataNotAvailableException if the WAL retention has removed the position
	 */
	@Nonnull
	WalReadResult<ChangeSystemCapture> readWal(
		@Nonnull WalPointer walPointer,
		@Nonnull Queue<ChangeSystemCapture> changeCatalogCaptures
	) {
		assertActive();
		// a version is owed once it is published and readable once it is written to the WAL, so the read is bounded by
		// both. The WAL's last written version covers the whole log rather than its active file, which holds nothing
		// right after a rotation - and indefinitely after a crash before the first append to it
		final long readUpToVersion = Math.min(this.version.get(), this.evita.getLastVersionInMutationStream());
		if (walPointer.version() > readUpToVersion) {
			return new WalReadResult<>(null, readUpToVersion);
		}
		WalReadResult.assertPositionRetained(
			walPointer, this.evita.getFirstReplayableVersion(), RetentionFailureFactory.PLAIN
		);
		// we must not use the shared predicate, because this method is called from subscriber thread
		// and the shared predicate is not thread-safe
		final MutationPredicate localPredicate = new VersionAndIndexPredicate(
			new MutationPredicateContext(StreamDirection.FORWARD),
			walPointer.version(), walPointer.index(),
			Comparator.naturalOrder(),
			Comparator.naturalOrder()
		);
		try (
			// the version named here is published, so it is in the WAL - failing to reach it is damage, not the
			// end of the data
			final Stream<EngineMutation<?>> committedMutationStream = this.evita.getCommittedLiveMutationStream(
				walPointer.version(), readUpToVersion, VersionSource.INTERNAL
			)
		) {
			// Track the last capture that was successfully added to the queue
			final AtomicReference<Optional<ChangeSystemCapture>> lastCapture = new AtomicReference<>(Optional.empty());

			// Process the mutation stream and count the number of events sent
			final long sentEvents = committedMutationStream
				// Stop processing when the queue is full
				.takeWhile(
					// Convert each mutation to change catalog captures
					// We read mutation always with the body, the body is stripped at subscription if not needed
					mutation -> mutation.toChangeSystemCapture(localPredicate, ChangeCaptureContent.BODY)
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
			final Optional<ChangeSystemCapture> changeCatalogCapture = lastCapture.get();
			if (log.isDebugEnabled() && changeCatalogCapture.isPresent()) {
				log.debug(
					"Read {} CDC events since the engine version {}/{}, until {}/{}.",
					sentEvents,
					walPointer.version(),
					walPointer.index(),
					changeCatalogCapture.get().version(),
					changeCatalogCapture.get().index()
				);
			} else if (log.isDebugEnabled()) {
				log.debug(
					"Read no new CDC events since the engine version {}/{}, until end of visible engine version {}.",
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
				ex, walPointer, this.evita::getFirstReplayableVersion, RetentionFailureFactory.PLAIN
			);
		}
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
	 * If no version has a positive count, releases all visible captures.
	 */
	private void clearUnusedDataInRingBuffer() {
		this.lock.lock();
		try {
			final long lowestAvailableVersion = this.lastCaptures.getEffectiveStartCatalogVersion();
			for (final Long version : this.versionSubscribersCount.headMap(lowestAvailableVersion).keySet()) {
				this.versionSubscribersCount.remove(version, 0);
			}
			long lowestTrackedVersion = Long.MAX_VALUE;
			for (final Entry<Long, Integer> entry : this.versionSubscribersCount.entrySet()) {
				if (entry.getValue() > 0) {
					lowestTrackedVersion = entry.getKey();
					break;
				}
			}
			// Captures can already be in the buffer before their version is visible.
			final long firstUnpublishedVersion = this.lastCaptures.getEffectiveLastCatalogVersion() + 1L;
			final long trimBeforeVersion = Math.min(lowestTrackedVersion, firstUnpublishedVersion);
			if (trimBeforeVersion > lowestAvailableVersion) {
				this.lastCaptures.clearAllUntil(trimBeforeVersion);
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
		// subscription, see `subscribe`. Moves stay outside the lock and can raise this count again, hence the
		// expected-zero removal.
		this.lock.lock();
		try {
			if (this.versionSubscribersCount.remove(firstEntry.getKey(), 0)) {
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
	 * The subscriber's per-request engine-mutation predicate (registered in
	 * {@link #mutationFilters}) is applied as captures are transferred — captures rejected by the
	 * predicate (e.g. a HOST-only subscriber receiving an engine mutation) are silently
	 * dropped, but the copy keeps going past them, and a fill that examined everything visible lets the
	 * subscription continue after it (see {@link DefaultChangeCaptureSubscription#markExaminedThrough(long)}), so
	 * filtered traffic neither stalls the subscriber nor leaves it re-reading the same stretch of history.
	 *
	 * After updating the subscription's tracked version, the fill removes a zero count it finds at the lowest version
	 * and trims the ring buffer up to the next counted version, never past the first unpublished one - see
	 * {@link #releaseStaleFirstVersion(Entry)}. The publisher lock is taken only when that count reads zero.
	 *
	 * @param walPointer            the WAL pointer indicating where to start filling from
	 * @param subscription          the subscription whose queue is filled and whose tracked version moves
	 * @param changeCatalogCaptures the queue to fill with system change captures
	 */
	private void fillBuffer(
		@Nonnull WalPointer walPointer,
		@Nonnull DefaultChangeCaptureSubscription<ChangeSystemCapture> subscription,
		@Nonnull Queue<ChangeSystemCapture> changeCatalogCaptures
	) {
		Optional<ChangeSystemCapture> lastCapture;

		// Wrap the subscriber queue with the per-subscriber mutation predicate so rejected
		// captures (e.g. engine mutations for a HOST-only subscriber) are silently
		// dropped without breaking copyTo's "stop when offer returns false" semantics.
		final Predicate<ChangeSystemCapture> mutationFilter = this.mutationFilters.getOrDefault(
			subscription.getSubscriptionId(),
			capture -> true
		);
		final Queue<ChangeSystemCapture> filteringQueue = new FilteringQueueAdapter(
			changeCatalogCaptures, mutationFilter
		);

		// the newest version whose every capture this fill examined, provided it was not cut short by a full queue
		long examinedThroughVersion;

		// Check if the requested version is older than what we have in the ring buffer
		if (walPointer.version() < this.lastCaptures.getEffectiveStartCatalogVersion()) {
			// If so, we need to read the WAL from the disk and process manually
			final WalReadResult<ChangeSystemCapture> walRead = readWal(walPointer, filteringQueue);
			lastCapture = Optional.ofNullable(walRead.lastCapture());
			examinedThroughVersion = walRead.examinedThroughVersion();
		} else {
			try {
				// read before the copy - the copy then reaches at least this far, because the captures of a version
				// are offered before the version becomes visible
				examinedThroughVersion = this.lastCaptures.getEffectiveLastCatalogVersion();
				// Try to copy data from the ring buffer in synchronized block for efficiency
				lastCapture = this.lastCaptures.copyTo(walPointer, filteringQueue);
			} catch (OutsideScopeException e) {
				// We detected that we're outside the ring buffer in the locked scope
				// This can happen if the buffer was updated between our check and the actual copy
				final WalReadResult<ChangeSystemCapture> walRead = readWal(walPointer, filteringQueue);
				lastCapture = Optional.ofNullable(walRead.lastCapture());
				examinedThroughVersion = walRead.examinedThroughVersion();
			}
		}

		// a fill that left room in the queue ran out of captures, not of space, so it examined every version up to
		// the bound and queued each match - the subscription may continue after it even if nothing matched, which
		// is what keeps a subscriber whose filter rejects most captures from falling behind the WAL retention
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

	/**
	 * Queue adapter that applies a {@link Predicate} on every {@link Queue#offer(Object)} call:
	 * accepted items are forwarded to the wrapped queue verbatim; rejected items are silently
	 * dropped while the adapter still reports `true` to the caller so the upstream copy loop
	 * keeps advancing past filtered entries instead of stalling.
	 *
	 * Only `offer` is supported — the ring buffer's `copyTo` and the WAL reader use exclusively
	 * `offer` to feed the subscriber's queue, and every other read/write/iteration delegates to
	 * the wrapped queue so the subscription's `consumeQueue` sees a normal queue afterwards.
	 */
	private static final class FilteringQueueAdapter
		extends AbstractQueue<ChangeSystemCapture> {

		@Nonnull private final Queue<ChangeSystemCapture> delegate;
		@Nonnull private final Predicate<ChangeSystemCapture> filter;

		FilteringQueueAdapter(
			@Nonnull Queue<ChangeSystemCapture> delegate,
			@Nonnull Predicate<ChangeSystemCapture> filter
		) {
			this.delegate = delegate;
			this.filter = filter;
		}

		@Override
		public boolean offer(ChangeSystemCapture capture) {
			if (!this.filter.test(capture)) {
				// Drop rejected captures but tell the upstream loop the offer succeeded so the
				// WAL pointer keeps advancing — otherwise a HOST-only subscriber would
				// stall the moment any engine mutation appears in the buffer.
				return true;
			}
			return this.delegate.offer(capture);
		}

		@Nullable
		@Override
		public ChangeSystemCapture poll() {
			return this.delegate.poll();
		}

		@Nullable
		@Override
		public ChangeSystemCapture peek() {
			return this.delegate.peek();
		}

		@Nonnull
		@Override
		public Iterator<ChangeSystemCapture> iterator() {
			return this.delegate.iterator();
		}

		@Override
		public int size() {
			return this.delegate.size();
		}
	}

}
