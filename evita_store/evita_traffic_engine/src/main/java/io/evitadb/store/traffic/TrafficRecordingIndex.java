/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.store.traffic;


import com.carrotsearch.hppc.ObjectIntHashMap;
import com.carrotsearch.hppc.ObjectIntMap;
import com.carrotsearch.hppc.cursors.ObjectIntCursor;
import io.evitadb.api.requestResponse.trafficRecording.Label;
import io.evitadb.api.requestResponse.trafficRecording.SessionCloseContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionStartContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingWithLabels;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.TransactionalLayerProducer;
import io.evitadb.core.transaction.memory.TransactionalObjectVersion;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.function.TriConsumer;
import io.evitadb.index.bPlusTree.TransactionalObjectBPlusTree;
import io.evitadb.index.bPlusTree.TransactionalObjectBPlusTree.Entry;
import io.evitadb.index.map.TransactionalMap;
import io.evitadb.spi.store.catalog.trafficRecorder.model.SessionLocation;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;
import io.evitadb.roaringbitmap.ImmutableLongBitmapDataProvider;
import io.evitadb.roaringbitmap.ImmutableLongBitmapDataProvider.RoaringOfLong;
import io.evitadb.roaringbitmap.PersistentLongRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * This class contains live, updated in-memory index of the content of the disk ring buffer file. It is used to quickly
 * locate the position of the session in the file and handle {@link #getSessionStream(TrafficRecordingCaptureRequest)}
 * that provides a stream of all the {@link SessionLocation} objects that match the client request.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class TrafficRecordingIndex implements
	TransactionalLayerProducer<Void, TrafficRecordingIndex>,
	Serializable {
	@Serial private static final long serialVersionUID = 1416655137041708718L;
	@Getter private final long id = TransactionalObjectVersion.SEQUENCE.nextId();

	/**
	 * Map of session positions in the disk buffer file.
	 */
	private final TransactionalMap<Long, SessionLocation> sessionLocationIndex;
	private final TransactionalMap<UUID, Long> sessionIdIndex;
	private final TransactionalMap<Long, SessionDescriptor> sessionUuidIndex;
	private final TransactionalObjectBPlusTree<Long, Long> sessionSequenceOrderIndex;
	private final TransactionalObjectBPlusTree<SessionCreation, Long> sessionCreationIndex;
	private final TransactionalObjectBPlusTree<SessionCreation, Long> sessionEndIndex;
	private final TransactionalObjectBPlusTree<SessionValue, Long> sessionDurationIndex;
	private final TransactionalObjectBPlusTree<SessionValue, Long> sessionBytesFetchedIndex;
	private final TransactionalObjectBPlusTree<Label, TransactionalObjectBPlusTree<Long, Long>> labelIndex;
	private final TransactionalObjectBPlusTree<Label, TransactionalObjectBPlusTree<Long, Long>> stringLabelIndex;
	private final TransactionalMap<TrafficRecordingType, TransactionalObjectBPlusTree<Long, Long>> sessionRecordingTypeIndex;

	/**
	 * Converts an iterator of Long values into a PersistentLongRoaringBitmap by adding each element from the iterator
	 * to the bitmap.
	 *
	 * @param it an iterator of Long values to be added to the PersistentLongRoaringBitmap, must not be null
	 * @return a PersistentLongRoaringBitmap containing all Long values from the iterator
	 */
	@Nonnull
	private static PersistentLongRoaringBitmap toRoaringBitmap(@Nonnull Iterator<Long> it) {
		final PersistentLongRoaringBitmap bitmap = new PersistentLongRoaringBitmap();
		while (it.hasNext()) {
			bitmap.add(it.next());
		}
		return bitmap;
	}

	/**
	 * Inserts a session sequence order value into a transactional B+ tree. If the provided tree is null,
	 * a new tree instance will be created and the value will be inserted into it.
	 *
	 * @param values               The transactional B+ tree where the session sequence order will be inserted.
	 *                             If null, a new tree instance will be created.
	 * @param sessionSequenceOrder The session sequence order value to be inserted into the tree.
	 *                             Must not be null.
	 * @return The transactional B+ tree with the session sequence order inserted.
	 */
	@Nonnull
	private static TransactionalObjectBPlusTree<Long, Long> insertSessionSequenceOrderToTree(
		@Nullable TransactionalObjectBPlusTree<Long, Long> values,
		@Nonnull Long sessionSequenceOrder
	) {
		if (values == null) {
			values = new TransactionalObjectBPlusTree<>(Long.class, Long.class);
		}
		final Long seqOrder = Objects.requireNonNull(sessionSequenceOrder);
		values.insert(seqOrder, seqOrder);
		return values;
	}

	public TrafficRecordingIndex() {
		this.sessionLocationIndex = new TransactionalMap<>(CollectionUtils.createHashMap(1_024));
		this.sessionIdIndex = new TransactionalMap<>(CollectionUtils.createHashMap(1_024));
		this.sessionUuidIndex = new TransactionalMap<>(CollectionUtils.createHashMap(1_024));
		this.sessionSequenceOrderIndex = new TransactionalObjectBPlusTree<>(Long.class, Long.class);
		this.sessionCreationIndex = new TransactionalObjectBPlusTree<>(SessionCreation.class, Long.class);
		this.sessionEndIndex = new TransactionalObjectBPlusTree<>(SessionCreation.class, Long.class);
		this.sessionDurationIndex = new TransactionalObjectBPlusTree<>(SessionValue.class, Long.class);
		this.sessionBytesFetchedIndex = new TransactionalObjectBPlusTree<>(SessionValue.class, Long.class);
		//noinspection unchecked,rawtypes
		this.labelIndex = new TransactionalObjectBPlusTree<>(
			Label.class,
			TransactionalObjectBPlusTree.genericClass(),
			TransactionalObjectBPlusTree.class::cast
		);
		//noinspection unchecked,rawtypes
		this.stringLabelIndex = new TransactionalObjectBPlusTree<>(
			Label.class,
			TransactionalObjectBPlusTree.genericClass(),
			TransactionalObjectBPlusTree.class::cast
		);
		//noinspection unchecked,rawtypes
		this.sessionRecordingTypeIndex = new TransactionalMap<>(
			CollectionUtils.createHashMap(TrafficRecordingType.values().length),
			TransactionalObjectBPlusTree.class::cast
		);
	}

	private TrafficRecordingIndex(
		@Nonnull Map<Long, SessionLocation> sessionLocationIndex,
		@Nonnull Map<UUID, Long> sessionIdIndex,
		@Nonnull Map<Long, SessionDescriptor> sessionUuidIndex,
		@Nonnull TransactionalObjectBPlusTree<Long, Long> sessionSequenceOrderIndex,
		@Nonnull TransactionalObjectBPlusTree<SessionCreation, Long> sessionCreationIndex,
		@Nonnull TransactionalObjectBPlusTree<SessionCreation, Long> sessionEndIndex,
		@Nonnull TransactionalObjectBPlusTree<SessionValue, Long> sessionDurationIndex,
		@Nonnull TransactionalObjectBPlusTree<SessionValue, Long> sessionBytesFetchedIndex,
		@Nonnull TransactionalObjectBPlusTree<Label, TransactionalObjectBPlusTree<Long, Long>> labelIndex,
		@Nonnull TransactionalObjectBPlusTree<Label, TransactionalObjectBPlusTree<Long, Long>> stringLabelIndex,
		@Nonnull Map<TrafficRecordingType, TransactionalObjectBPlusTree<Long, Long>> sessionRecordingTypeIndex
	) {
		this.sessionLocationIndex = new TransactionalMap<>(sessionLocationIndex);
		this.sessionIdIndex = new TransactionalMap<>(sessionIdIndex);
		this.sessionUuidIndex = new TransactionalMap<>(sessionUuidIndex);
		this.sessionSequenceOrderIndex = sessionSequenceOrderIndex;
		this.sessionCreationIndex = sessionCreationIndex;
		this.sessionEndIndex = sessionEndIndex;
		this.sessionDurationIndex = sessionDurationIndex;
		this.sessionBytesFetchedIndex = sessionBytesFetchedIndex;
		this.labelIndex = labelIndex;
		this.stringLabelIndex = stringLabelIndex;
		//noinspection unchecked,rawtypes
		this.sessionRecordingTypeIndex = new TransactionalMap<>(
			sessionRecordingTypeIndex,
			TransactionalObjectBPlusTree.class::cast
		);
	}

	/**
	 * Sets up a session by storing the given session location in an internal index.
	 *
	 * @param sessionLocation the session location to be added to the index, must not be null
	 */
	public void setupSession(@Nonnull SessionLocation sessionLocation) {
		this.sessionLocationIndex.put(
			sessionLocation.sequenceOrder(),
			sessionLocation
		);
	}

	/**
	 * Sets up a session by storing the given session location in an internal index and already collected data in
	 * the memory.
	 *
	 * @param sessionLocation   the session location to be added to the index, must not be null
	 * @param sessionId         the session id
	 * @param created           the time when the session was created
	 * @param durationInMillis  the duration of the session in milliseconds
	 * @param bytesFetchedTotal the total number of bytes fetched in the session
	 * @param recordingTypes    the types of traffic recordings that were observed in the session
	 * @param labels            the labels recorded by the session
	 */
	public void setupSession(
		@Nonnull SessionLocation sessionLocation,
		@Nonnull UUID sessionId,
		@Nonnull OffsetDateTime created,
		int durationInMillis,
		int bytesFetchedTotal,
		@Nonnull Set<TrafficRecordingType> recordingTypes,
		@Nonnull Set<Label> labels
	) {
		final Long sessionSequenceOrder = sessionLocation.sequenceOrder();
		final SessionLocation previousLocation = this.sessionLocationIndex.putIfAbsent(
			sessionSequenceOrder,
			sessionLocation
		);
		// the file reader should not be ever faster, but this a safety check, for avoiding double indexing
		if (previousLocation == null) {
			// index data
			this.sessionIdIndex.put(sessionId, sessionSequenceOrder);
			this.sessionUuidIndex.put(
				sessionSequenceOrder,
				new SessionDescriptor(
					sessionSequenceOrder, sessionId, created,
					durationInMillis, bytesFetchedTotal, recordingTypes, Set.copyOf(labels)
				)
			);
			this.sessionSequenceOrderIndex.insert(sessionSequenceOrder, sessionSequenceOrder);
			this.sessionCreationIndex.insert(new SessionCreation(created, sessionSequenceOrder), sessionSequenceOrder);
			this.sessionEndIndex.insert(
				new SessionCreation(endOfSession(created, durationInMillis), sessionSequenceOrder), sessionSequenceOrder
			);
			this.sessionDurationIndex.insert(
				new SessionValue(durationInMillis, sessionSequenceOrder), sessionSequenceOrder
			);
			this.sessionBytesFetchedIndex.insert(
				new SessionValue(bytesFetchedTotal, sessionSequenceOrder), sessionSequenceOrder
			);
			for (TrafficRecordingType recordingType : recordingTypes) {
				this.sessionRecordingTypeIndex.computeIfAbsent(
					recordingType,
					__ -> new TransactionalObjectBPlusTree<>(Long.class, Long.class)
				).insert(sessionSequenceOrder, sessionSequenceOrder);
			}
			for (Label label : labels) {
				this.labelIndex.upsert(
					label,
					values -> insertSessionSequenceOrderToTree(values, sessionSequenceOrder)
				);
				this.stringLabelIndex.upsert(
					new Label(label.name(), EvitaDataTypes.formatValue(label.value())),
					values -> insertSessionSequenceOrderToTree(values, sessionSequenceOrder)
				);
			}
		}
	}

	/**
	 * Removes a session and its entries from the indexes.
	 *
	 * @param sessionSequenceOrder the sequence order of the session to be removed
	 */
	public void removeSession(long sessionSequenceOrder) {
		this.sessionLocationIndex.remove(sessionSequenceOrder);
		removeSessionFromIndexes(sessionSequenceOrder);
	}

	/**
	 * Indexes a given traffic recording based on its type. The method updates internal indexes
	 * to keep track of session-related data. The session sequence order is used as a key for these indexes.
	 *
	 * @param sessionSequenceOrder the sequence order of the session to be used in indexing
	 * @param recording            the traffic recording to be indexed
	 */
	public void indexRecording(long sessionSequenceOrder, @Nonnull TrafficRecording recording) {
		final SessionDescriptor sessionDescriptor;
		if (recording instanceof SessionStartContainer ssc) {
			this.sessionIdIndex.put(ssc.sessionId(), sessionSequenceOrder);
			sessionDescriptor = new SessionDescriptor(
				sessionSequenceOrder,
				ssc.sessionId(),
				ssc.created(),
				ssc.durationInMilliseconds(),
				ssc.ioFetchedSizeBytes(),
				EnumSet.noneOf(TrafficRecordingType.class),
				CollectionUtils.createHashSet(16)
			);
			this.sessionUuidIndex.put(sessionSequenceOrder, sessionDescriptor);
			this.sessionSequenceOrderIndex.insert(sessionSequenceOrder, sessionSequenceOrder);
			this.sessionCreationIndex.insert(
				new SessionCreation(ssc.created(), sessionSequenceOrder), sessionSequenceOrder
			);
			this.sessionEndIndex.insert(
				new SessionCreation(endOfSession(ssc.created(), ssc.durationInMilliseconds()), sessionSequenceOrder),
				sessionSequenceOrder
			);
			this.sessionDurationIndex.insert(
				new SessionValue(ssc.durationInMilliseconds(), sessionSequenceOrder), sessionSequenceOrder
			);
			this.sessionBytesFetchedIndex.insert(
				new SessionValue(ssc.ioFetchedSizeBytes(), sessionSequenceOrder), sessionSequenceOrder
			);
		} else {
			sessionDescriptor = this.sessionUuidIndex.get(sessionSequenceOrder);
		}
		indexRecording(recording, sessionDescriptor);
	}

	/**
	 * Retrieves a stream of session locations filtered by the criteria specified in the given
	 * TrafficRecordingCaptureRequest. The stream provides access to session data that can be
	 * processed lazily.
	 *
	 * @param request the TrafficRecordingCaptureRequest containing criteria for filtering the sessions,
	 *                must not be null
	 * @return a stream of SessionLocation objects that match the specified criteria
	 */
	@Nonnull
	public Stream<SessionLocation> getSessionStream(@Nonnull TrafficRecordingCaptureRequest request) {
		final List<PersistentLongRoaringBitmap> streams = Stream.of(
				Stream.of(
						request.sinceSessionSequenceId() == null ? null : this.sessionSequenceOrderIndex.greaterOrEqualValueIterator(request.sinceSessionSequenceId()),
						request.since() == null ? null : this.sessionEndIndex.greaterOrEqualValueIterator(
							new SessionCreation(request.since(), Long.MIN_VALUE)
						),
						request.longerThan() == null ? null : this.sessionDurationIndex.greaterOrEqualValueIterator(
							SessionValue.atLeast(Math.toIntExact(request.longerThan().toMillis()))
						),
						request.fetchingMoreBytesThan() == null ? null :
							this.sessionBytesFetchedIndex.greaterOrEqualValueIterator(
								SessionValue.atLeast(request.fetchingMoreBytesThan())
							)
					)
					.filter(Objects::nonNull)
					.map(TrafficRecordingIndex::toRoaringBitmap),
				getSessionMatchingStream(request.sessionId()),
				getTypesMatchingStream(request.types()),
				getLabelsMatchingStream(request.labelsGroupedByName())
			)
			.flatMap(UnaryOperator.identity())
			.filter(Objects::nonNull)
			.toList();

		if (streams.isEmpty()) {
			return StreamSupport.stream(
					Spliterators.spliteratorUnknownSize(this.sessionSequenceOrderIndex.keyIterator(), Spliterator.DISTINCT | Spliterator.ORDERED),
					false
				)
				.map(this.sessionLocationIndex::get)
				.filter(Objects::nonNull);
		} else {
			return streams.stream()
				.reduce((a, b) -> PersistentLongRoaringBitmap.and(a, b))
				.stream().flatMapToLong(ImmutableLongBitmapDataProvider::stream)
				.mapToObj(this.sessionLocationIndex::get)
				.filter(Objects::nonNull);
		}
	}

	/**
	 * Retrieves a stream of session locations filtered by the criteria specified in the given
	 * TrafficRecordingCaptureRequest. The stream provides access to session data that can be
	 * processed lazily.
	 *
	 * @param request the TrafficRecordingCaptureRequest containing criteria for filtering the sessions,
	 *                must not be null
	 * @return a stream of SessionLocation objects that match the specified criteria
	 */
	@Nonnull
	public Stream<SessionLocation> getSessionReversedStream(@Nonnull TrafficRecordingCaptureRequest request) {
		final List<PersistentLongRoaringBitmap> streams = Stream.of(
				Stream.of(
						request.sinceSessionSequenceId() == null ? null : this.sessionSequenceOrderIndex.lesserOrEqualValueIterator(request.sinceSessionSequenceId()),
						request.since() == null ? null : this.sessionCreationIndex.lesserOrEqualValueIterator(
							new SessionCreation(request.since(), Long.MAX_VALUE)
						),
						// these two are minimal values, they do not depend on the direction of the reading
						request.longerThan() == null ?
							null :
							this.sessionDurationIndex.greaterOrEqualValueIterator(
								SessionValue.atLeast(Math.toIntExact(request.longerThan().toMillis()))
							),
						request.fetchingMoreBytesThan() == null ?
							null :
							this.sessionBytesFetchedIndex.greaterOrEqualValueIterator(
								SessionValue.atLeast(request.fetchingMoreBytesThan())
							)
					)
					.filter(Objects::nonNull)
					.map(TrafficRecordingIndex::toRoaringBitmap),
				getSessionMatchingStream(request.sessionId()),
				getTypesMatchingStream(request.types()),
				getLabelsMatchingStream(request.labelsGroupedByName())
			)
			.flatMap(UnaryOperator.identity())
			.filter(Objects::nonNull)
			.toList();

		if (streams.isEmpty()) {
			return StreamSupport.stream(
					Spliterators.spliteratorUnknownSize(this.sessionSequenceOrderIndex.keyReverseIterator(), Spliterator.DISTINCT | Spliterator.ORDERED),
					false
				)
				.map(this.sessionLocationIndex::get)
				.filter(Objects::nonNull);
		} else {
			return streams.stream()
				.reduce((a, b) -> PersistentLongRoaringBitmap.and(a, b))
				.stream()
				.flatMapToLong(it -> {
					int characteristics = Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SIZED;
					Spliterator.OfLong x = Spliterators.spliterator(new RoaringOfLong(it.getReverseLongIterator()), it.getLongCardinality(), characteristics);
					return StreamSupport.longStream(x, false);
				})
				.mapToObj(this.sessionLocationIndex::get)
				.filter(Objects::nonNull);
		}
	}

	@Override
	public Void createLayer() {
		return null;
	}

	@Override
	public void removeLayer(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
		this.sessionLocationIndex.removeLayer(transactionalLayer);
		this.sessionIdIndex.removeLayer(transactionalLayer);
		this.sessionUuidIndex.removeLayer(transactionalLayer);
		this.sessionSequenceOrderIndex.removeLayer(transactionalLayer);
		this.sessionCreationIndex.removeLayer(transactionalLayer);
		this.sessionEndIndex.removeLayer(transactionalLayer);
		this.sessionDurationIndex.removeLayer(transactionalLayer);
		this.sessionBytesFetchedIndex.removeLayer(transactionalLayer);
		this.labelIndex.removeLayer(transactionalLayer);
		this.stringLabelIndex.removeLayer(transactionalLayer);
		this.sessionRecordingTypeIndex.removeLayer(transactionalLayer);
	}

	@Nonnull
	@Override
	public TrafficRecordingIndex createCopyWithMergedTransactionalMemory(@Nullable Void layer, @Nonnull TransactionalLayerMaintainer transactionalLayer) {
		return new TrafficRecordingIndex(
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionLocationIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionIdIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionUuidIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionSequenceOrderIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionCreationIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionEndIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionDurationIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionBytesFetchedIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.labelIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.stringLabelIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.sessionRecordingTypeIndex)
		);
	}

	/**
	 * Retrieves a stream of label names that start with the given prefix, ordered by their cardinality.
	 *
	 * @param nameStartingWith the prefix that the label names should start with, must not be null
	 * @return a stream of label names that match the prefix, ordered by cardinality, never null
	 */
	@Nonnull
	public Collection<String> getLabelsNamesOrderedByCardinality(@Nullable String nameStartingWith, int limit) {
		final Iterator<Entry<Label, TransactionalObjectBPlusTree<Long, Long>>> it = nameStartingWith == null ?
			this.labelIndex.entryIterator() :
			this.labelIndex.greaterOrEqualEntryIterator(new Label(nameStartingWith, null));
		final ObjectIntMap<String> cardinalities = new ObjectIntHashMap<>(256);
		while (it.hasNext()) {
			final Entry<Label, TransactionalObjectBPlusTree<Long, Long>> entry = it.next();
			final Label nextLabel = entry.key();
			if (nameStartingWith == null || nextLabel.name().startsWith(nameStartingWith)) {
				final int labelCardinality = entry.value().size();
				cardinalities.putOrAdd(nextLabel.name(), labelCardinality, labelCardinality);
			} else {
				break;
			}
		}
		final List<LabelWithCardinality> labels = new ArrayList<>(cardinalities.size());
		for (ObjectIntCursor<String> cardinality : cardinalities) {
			labels.add(new LabelWithCardinality(cardinality.key, cardinality.value));
		}

		labels.sort(Comparator.comparingInt(LabelWithCardinality::cardinality).reversed().thenComparing(LabelWithCardinality::label));
		return labels.stream()
			.map(LabelWithCardinality::label)
			.limit(limit)
			.toList();
	}

	/**
	 * Returns the formatted values of a label, ordered by the number of sessions that recorded each value.
	 *
	 * @param nameEquals the exact label name
	 * @param valueStartingWith prefix of the value, with or without the opening quote, or null for all values
	 * @param limit maximum number of returned values
	 * @return matching label values in cardinality order
	 */
	@Nonnull
	public Collection<String> getLabelValuesOrderedByCardinality(@Nonnull String nameEquals, @Nullable String valueStartingWith, int limit) {
		final ObjectIntMap<String> cardinalities = new ObjectIntHashMap<>(256);
		collectLabelValues(nameEquals, valueStartingWith, cardinalities);
		if (valueStartingWith != null && !valueStartingWith.isEmpty() && !valueStartingWith.startsWith("'")) {
			collectLabelValues(nameEquals, "'" + valueStartingWith, cardinalities);
		}
		final List<LabelWithCardinality> labels = new ArrayList<>(cardinalities.size());
		for (ObjectIntCursor<String> cardinality : cardinalities) {
			labels.add(new LabelWithCardinality(cardinality.key, cardinality.value));
		}

		labels.sort(Comparator.comparingInt(LabelWithCardinality::cardinality).reversed().thenComparing(LabelWithCardinality::label));
		return labels.stream()
			.map(LabelWithCardinality::label)
			.limit(limit)
			.map(Object::toString)
			.toList();
	}

	/**
	 * Collects one contiguous range of formatted values for the requested label.
	 *
	 * @param name the exact label name
	 * @param prefix the formatted value prefix, or null to collect every value of the label
	 * @param cardinalities the collected values and their session counts
	 */
	private void collectLabelValues(
		@Nonnull String name, @Nullable String prefix, @Nonnull ObjectIntMap<String> cardinalities
	) {
		final Iterator<Entry<Label, TransactionalObjectBPlusTree<Long, Long>>> it =
			this.stringLabelIndex.greaterOrEqualEntryIterator(new Label(name, prefix));
		while (it.hasNext()) {
			final Entry<Label, TransactionalObjectBPlusTree<Long, Long>> entry = it.next();
			final Label label = entry.key();
			final String value = (String) Objects.requireNonNull(label.value());
			if (!label.name().equals(name) || (prefix != null && !value.startsWith(prefix))) {
				break;
			}
			cardinalities.put(value, entry.value().size());
		}
	}

	/**
	 * Retrieves a stream of PersistentLongRoaringBitmap objects that represent the intersection of the results of searching
	 * the label index for each label in the given array. Each label in the provided array is matched against
	 * the internal label index. If the corresponding bitmaps for all matches can be intersected, the resulting
	 * bitmap is returned as part of the stream. A label name without any matching value contributes an empty bitmap.
	 *
	 * @param labels requested values grouped by label name
	 * @return the intersection of matching sessions, or an empty stream when there is no label criterion
	 */
	@Nonnull
	private Stream<PersistentLongRoaringBitmap> getLabelsMatchingStream(@Nonnull Map<String, List<Serializable>> labels) {
		return labels.entrySet()
			.stream()
			.map(
				entry -> Stream.concat(
						entry.getValue().stream()
							.map(value -> new Label(entry.getKey(), value))
							.map(this.labelIndex::search),
						entry.getValue().stream()
							.map(value -> new Label(entry.getKey(), value))
							.map(this.stringLabelIndex::search)
				)
				.filter(Optional::isPresent)
				.map(Optional::get)
				.map(TransactionalObjectBPlusTree::valueIterator)
				.map(TrafficRecordingIndex::toRoaringBitmap)
				.reduce((a, b) -> PersistentLongRoaringBitmap.or(a, b))
				.orElseGet(PersistentLongRoaringBitmap::new))
			.reduce((a, b) -> PersistentLongRoaringBitmap.and(a, b))
			.stream();
	}

	/**
	 * Retrieves a stream of PersistentLongRoaringBitmap objects based on the given array of TrafficRecordingType.
	 * If the input array is null, an empty stream is returned. Otherwise, for each type in the array,
	 * it fetches the corresponding session recording type index, filters out null values,
	 * converts them to PersistentLongRoaringBitmap instances, and combines them using a logical OR operation.
	 *
	 * @param types an array of TrafficRecordingType objects, may be null.
	 *              If null, an empty stream is returned.
	 * @return a Stream of PersistentLongRoaringBitmap objects representing the combined bitmaps
	 * for the provided types, or an empty stream if the input is null.
	 */
	@Nonnull
	private Stream<PersistentLongRoaringBitmap> getTypesMatchingStream(@Nullable TrafficRecordingType[] types) {
		return types == null ?
			Stream.empty() :
			Stream.of(Arrays.stream(types).map(this.sessionRecordingTypeIndex::get)
				.filter(Objects::nonNull)
				.map(TransactionalObjectBPlusTree::valueIterator)
				.map(TrafficRecordingIndex::toRoaringBitmap)
				.reduce((a, b) -> PersistentLongRoaringBitmap.or(a, b))
				.orElseGet(PersistentLongRoaringBitmap::new));
	}

	/**
	 * Retrieves a stream of PersistentLongRoaringBitmap that corresponds to the provided session UUIDs.
	 *
	 * @param uuids an array of UUIDs representing session identifiers. May be null, in which case an empty stream is returned.
	 * @return a stream containing PersistentLongRoaringBitmap objects created from the provided session UUIDs. If the input is null, an empty stream is returned.
	 */
	@Nonnull
	private Stream<PersistentLongRoaringBitmap> getSessionMatchingStream(@Nullable UUID[] uuids) {
		return uuids == null ?
			Stream.empty() :
			Stream.of(
				toRoaringBitmap(
					Arrays.stream(uuids).map(this.sessionIdIndex::get)
						.filter(Objects::nonNull)
						.iterator()
				)
			);
	}

	/**
	 * Updates the session indexes with the metrics, recording type and labels from a record.
	 *
	 * @param trafficRecording  the traffic recording containing session-specific data to be indexed, must not be null
	 * @param sessionDescriptor the descriptor of the session being indexed, must not be null
	 */
	private void indexRecording(
		@Nonnull TrafficRecording trafficRecording,
		@Nonnull SessionDescriptor sessionDescriptor
	) {
		sessionDescriptor.update(
			trafficRecording,
			(sso, previousValue, newValue) -> {
				this.sessionDurationIndex.delete(new SessionValue(previousValue, sso));
				this.sessionDurationIndex.insert(new SessionValue(newValue, sso), sso);
			},
			(sso, previousValue, newValue) -> {
				this.sessionBytesFetchedIndex.delete(new SessionValue(previousValue, sso));
				this.sessionBytesFetchedIndex.insert(new SessionValue(newValue, sso), sso);
			},
			(sso, newValue) ->
				this.sessionRecordingTypeIndex.computeIfAbsent(
						newValue,
						trt ->
							new TransactionalObjectBPlusTree<>(Long.class, Long.class))
					.insert(sso, sso)
		);

		final long sequence = sessionDescriptor.getSessionSequenceOrder();
		final OffsetDateTime recordedAt = trafficRecording instanceof SessionCloseContainer close ?
			endOfSession(close.created(), close.durationInMilliseconds()) : trafficRecording.created();
		if (recordedAt.isAfter(sessionDescriptor.end)) {
			this.sessionEndIndex.delete(new SessionCreation(sessionDescriptor.end, sequence));
			this.sessionEndIndex.insert(new SessionCreation(recordedAt, sequence), sequence);
			sessionDescriptor.end = recordedAt;
		}

		if (trafficRecording instanceof TrafficRecordingWithLabels labeledRecording) {
			for (Label label : labeledRecording.labels()) {
				sessionDescriptor.getLabels().add(label);
				this.labelIndex.upsert(
					label,
					values -> insertSessionSequenceOrderToTree(values, sequence)
				);
				this.stringLabelIndex.upsert(
					new Label(label.name(), EvitaDataTypes.formatValue(label.value())),
					values -> insertSessionSequenceOrderToTree(values, sequence)
				);
			}
		}
	}

	/**
	 * Removes the session's descriptor and its searchable values.
	 *
	 * @param sessionSequenceOrder the sequence order of the session to be removed from the indexes
	 */
	private void removeSessionFromIndexes(long sessionSequenceOrder) {
		final SessionDescriptor sessionDescriptor = this.sessionUuidIndex.remove(sessionSequenceOrder);
		if (sessionDescriptor != null) {
			this.sessionIdIndex.remove(sessionDescriptor.getSessionId());
			this.sessionSequenceOrderIndex.delete(sessionSequenceOrder);
			this.sessionCreationIndex.delete(new SessionCreation(sessionDescriptor.getCreated(), sessionSequenceOrder));
			this.sessionEndIndex.delete(new SessionCreation(sessionDescriptor.end, sessionSequenceOrder));
			this.sessionDurationIndex.delete(
				new SessionValue(sessionDescriptor.getMaxDurationInMillis(), sessionSequenceOrder)
			);
			this.sessionBytesFetchedIndex.delete(
				new SessionValue(sessionDescriptor.getMaxBytesFetchedTotal(), sessionSequenceOrder)
			);
			for (TrafficRecordingType recordingType : sessionDescriptor.getRecordingTypes()) {
				final TransactionalObjectBPlusTree<Long, Long> typeIndex = this.sessionRecordingTypeIndex.get(recordingType);
				if (typeIndex != null) {
					typeIndex.delete(sessionSequenceOrder);
				}
			}
			for (Label label : sessionDescriptor.getLabels()) {
				removeSessionFromLabel(this.labelIndex, label, sessionSequenceOrder);
				removeSessionFromLabel(
					this.stringLabelIndex,
					new Label(label.name(), EvitaDataTypes.formatValue(label.value())),
					sessionSequenceOrder
				);
			}
		}
	}

	/**
	 * Removes a session from the label and drops the label when its last session leaves.
	 *
	 * @param index the label index to update
	 * @param label the indexed label
	 * @param sessionSequenceOrder the evicted session's sequence order
	 */
	private static void removeSessionFromLabel(
		@Nonnull TransactionalObjectBPlusTree<Label, TransactionalObjectBPlusTree<Long, Long>> index,
		@Nonnull Label label,
		long sessionSequenceOrder
	) {
		index.search(label).ifPresent(sessions -> {
			sessions.delete(sessionSequenceOrder);
			if (sessions.size() == 0) {
				// Deleting the outer key also releases the discarded tree's transactional layer.
				index.delete(label);
			}
		});
	}

	/**
	 * Bounds the end of a session using the whole milliseconds stored in the recording.
	 *
	 * @param created time when the session was opened
	 * @param durationInMillis difference between the opening and closing epoch millisecond values
	 * @return the latest possible instant in the recorded closing millisecond
	 */
	@Nonnull
	private static OffsetDateTime endOfSession(@Nonnull OffsetDateTime created, int durationInMillis) {
		return created.truncatedTo(ChronoUnit.MILLIS).plus((long) durationInMillis + 1, ChronoUnit.MILLIS)
			.minusNanos(1);
	}

	/**
	 * Holds the indexed session values so they can be updated while scanning or removed on eviction.
	 */
	@Getter
	private static class SessionDescriptor {
		private final long sessionSequenceOrder;
		private final UUID sessionId;
		private final OffsetDateTime created;
		private OffsetDateTime end;
		private final Set<TrafficRecordingType> recordingTypes;
		private final Set<Label> labels;
		private int maxDurationInMillis;
		private int maxBytesFetchedTotal;

		public SessionDescriptor(
			long sessionSequenceOrder,
			@Nonnull UUID sessionId,
			@Nonnull OffsetDateTime created,
			int maxDurationInMillis,
			int maxBytesFetchedTotal,
			@Nonnull Set<TrafficRecordingType> recordingTypes,
			@Nonnull Set<Label> labels
		) {
			this.sessionSequenceOrder = sessionSequenceOrder;
			this.sessionId = sessionId;
			this.created = created;
			this.end = endOfSession(created, maxDurationInMillis);
			this.maxDurationInMillis = maxDurationInMillis;
			this.maxBytesFetchedTotal = maxBytesFetchedTotal;
			this.recordingTypes = recordingTypes;
			this.labels = labels;
		}

		/**
		 * Updates the session descriptor's state by comparing values from the provided
		 * {@code trafficRecording} and invoking the appropriate callbacks when new maximums or
		 * new traffic recording types are encountered.
		 *
		 * @param trafficRecording   the traffic recording containing values to be compared
		 *                           against the current state
		 * @param onMaxDuration      callback invoked when a new maximum duration is found;
		 *                           provides the session sequence order, the previous maximum,
		 *                           and the new maximum duration
		 * @param onMaxFetchBytes    callback invoked when a new maximum fetch size in bytes is found;
		 *                           provides the session sequence order, the previous maximum,
		 *                           and the new maximum fetch size in bytes
		 * @param onNewRecordingType callback invoked when a new recording type is encountered;
		 *                           provides the session sequence order and the new recording type
		 */
		public void update(
			@Nonnull TrafficRecording trafficRecording,
			@Nonnull TriConsumer<Long, Integer, Integer> onMaxDuration,
			@Nonnull TriConsumer<Long, Integer, Integer> onMaxFetchBytes,
			@Nonnull BiConsumer<Long, TrafficRecordingType> onNewRecordingType
		) {
			if (trafficRecording.durationInMilliseconds() > this.maxDurationInMillis) {
				onMaxDuration.accept(this.sessionSequenceOrder, this.maxDurationInMillis, trafficRecording.durationInMilliseconds());
				this.maxDurationInMillis = trafficRecording.durationInMilliseconds();
			}
			if (trafficRecording.ioFetchedSizeBytes() > this.maxBytesFetchedTotal) {
				onMaxFetchBytes.accept(this.sessionSequenceOrder, this.maxBytesFetchedTotal, trafficRecording.ioFetchedSizeBytes());
				this.maxBytesFetchedTotal = trafficRecording.ioFetchedSizeBytes();
			}
			if (this.recordingTypes.add(trafficRecording.type())) {
				onNewRecordingType.accept(this.sessionSequenceOrder, trafficRecording.type());
			}
		}
	}

	/**
	 * Represents a label and its associated cardinality. The label is a combination
	 * of a name and an optional value, which is used to describe and categorize
	 * session-related data. The cardinality indicates the count of objects or items
	 * associated with this particular label.
	 *
	 * This class is utilized within the context of indexing and querying operations
	 * to provide metadata about session recordings and their attributes along with
	 * their frequency or occurrence count.
	 *
	 * The label component must not be null, while the cardinality is an integer
	 * value representing its occurrence.
	 *
	 * @param label       the label object containing name and value, must not be null
	 * @param cardinality the count of items associated with the label
	 */
	private record LabelWithCardinality(
		@Nonnull String label,
		int cardinality
	) {
	}

	/**
	 * Index key made unique by the session, because many sessions share the same duration or fetched size.
	 *
	 * @param value the indexed duration or fetched size
	 * @param sessionSequenceOrder the session's sequence order
	 */
	private record SessionValue(int value, long sessionSequenceOrder) implements Comparable<SessionValue> {

		/**
		 * Returns the inclusive lower bound for a metric filter.
		 *
		 * @param value the least accepted value
		 * @return the first possible key with that value
		 */
		@Nonnull
		static SessionValue atLeast(int value) {
			return new SessionValue(value, Long.MIN_VALUE);
		}

		@Override
		public int compareTo(@Nonnull SessionValue other) {
			final int result = Integer.compare(this.value, other.value);
			return result == 0 ? Long.compare(this.sessionSequenceOrder, other.sessionSequenceOrder) : result;
		}
	}

	/**
	 * Index key that orders sessions by creation time and breaks ties by session sequence.
	 *
	 * @param created the time when the session was opened
	 * @param sessionSequenceOrder the session's sequence order
	 */
	private record SessionCreation(
		@Nonnull OffsetDateTime created, long sessionSequenceOrder
	) implements Comparable<SessionCreation> {

		@Override
		public int compareTo(@Nonnull SessionCreation other) {
			final int result = OffsetDateTime.timeLineOrder().compare(this.created, other.created);
			return result == 0 ? Long.compare(this.sessionSequenceOrder, other.sessionSequenceOrder) : result;
		}
	}

}
