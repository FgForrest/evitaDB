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

package io.evitadb.core.sequence;

import io.evitadb.api.exception.IdentifierOverflowException;
import io.evitadb.core.collection.EntityCollection;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Optional.ofNullable;

/**
 * Sequence service is a "singleton" service that provide access to the "current sequences" for assigning new primary
 * keys. Sequences must shared among all instances of {@link EntityCollection} that may exist in parallel (for example
 * there are two simultaneous transaction that alter data of the same collection - either of them can commit or rollback
 * but the primary keys might be already returned to the client).
 *
 * Primary keys returned from sequences don't comply to isolation in ACID sense - and this is same even for standard
 * relational databases - see <a href="https://www.postgresql.org/docs/current/functions-sequence.html">PostgreSQL</a>
 * or <a href="https://stackoverflow.com/questions/2095917/sequences-not-affected-by-transactions">StackOverflow</a>.
 *
 * Sequences are always monotonic and there may be gaps in them when transaction that requested certain primary keys
 * were rolled back.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class SequenceService {
	/**
	 * The value {@link #nextValueOrExhausted(AtomicInteger)} returns instead of a value when the sequence has already
	 * handed out {@link Integer#MAX_VALUE}. An int sequence starts at the last value it handed out - `0` for a new one,
	 * never less - and hands out the values above it, so `0` is never a value it hands out.
	 */
	public static final int EXHAUSTED = 0;

	private final Map<SequenceKey, AtomicInteger> intSequences = new ConcurrentHashMap<>();
	private final Map<SequenceKey, AtomicLong> longSequences = new ConcurrentHashMap<>();

	/**
	 * Method returns existing sequence or creates new. Sequence is initialized with passed `initialValue` or can fast
	 * forward pk sequence to passed value if already exist and is lower. Sequences persistence is out of the scope of
	 * this class/instance.
	 *
	 * It is expected that some process outside will persist the sequence numbers along with the data to the persistent
	 * storage. Upon deserialization this method should be called with previously stored peek number in `initialValue`
	 * argument.
	 *
	 * Multiple threads are expected to use same sequence instance - thus {@link AtomicInteger} is used.
	 */
	public AtomicInteger getOrCreateSequence(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nullable Integer initialValue) {
		return getOrCreateSequenceInternal(catalog, sequenceType, null, initialValue);
	}

	/**
	 * Method returns existing sequence or creates new. Sequence is initialized with passed `initialValue` or can fast
	 * forward pk sequence to passed value if already exist and is lower. Sequences persistence is out of the scope of
	 * this class/instance.
	 *
	 * It is expected that some process outside will persist the sequence numbers along with the data to the persistent
	 * storage. Upon deserialization this method should be called with previously stored peek number in `initialValue`
	 * argument.
	 *
	 * Multiple threads are expected to use same sequence instance - thus {@link AtomicInteger} is used.
	 */
	public AtomicInteger getOrCreateSequence(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nonnull String entityType, @Nullable Integer initialValue) {
		return getOrCreateSequenceInternal(catalog, sequenceType, entityType, initialValue);
	}

	/**
	 * Method returns existing sequence or creates new. Sequence is initialized with passed `initialValue` or can fast
	 * forward pk sequence to passed value if already exist and is lower. Sequences persistence is out of the scope of
	 * this class/instance.
	 *
	 * It is expected that some process outside will persist the sequence numbers along with the data to the persistent
	 * storage. Upon deserialization this method should be called with previously stored peek number in `initialValue`
	 * argument.
	 *
	 * Multiple threads are expected to use same sequence instance - thus {@link AtomicLong} is used.
	 */
	public AtomicLong getOrCreateSequence(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nullable Long initialValue) {
		return getOrCreateSequenceInternal(catalog, sequenceType, null, initialValue);
	}

	/**
	 * Method returns existing sequence or creates new. Sequence is initialized with passed `initialValue` or can fast
	 * forward pk sequence to passed value if already exist and is lower. Sequences persistence is out of the scope of
	 * this class/instance.
	 *
	 * It is expected that some process outside will persist the sequence numbers along with the data to the persistent
	 * storage. Upon deserialization this method should be called with previously stored peek number in `initialValue`
	 * argument.
	 *
	 * Multiple threads are expected to use same sequence instance - thus {@link AtomicLong} is used.
	 */
	public AtomicLong getOrCreateSequence(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nonnull String entityType, @Nullable Long initialValue) {
		return getOrCreateSequenceInternal(catalog, sequenceType, entityType, initialValue);
	}

	/**
	 * Draws the next value of an int sequence obtained from {@link #getOrCreateSequence}, refusing to wrap: once the
	 * sequence has handed out {@link Integer#MAX_VALUE}, it is left untouched and {@link #EXHAUSTED} is returned
	 * instead of a value. A wrapped sequence would hand out negative values, which are no valid primary keys, and
	 * eventually values that are still in use.
	 *
	 * The caller turns {@link #EXHAUSTED} into the refusal {@link #exhausted(SequenceType, String, String)} builds,
	 * which is what keeps resolving the names that refusal carries off the path of every successful draw. Safe for
	 * concurrent callers - two of them never receive the same value, and the sequence never moves past the limit.
	 *
	 * @param sequence the sequence to draw from
	 * @return the drawn value, or {@link #EXHAUSTED} when the sequence has nothing left to hand out
	 */
	public static int nextValueOrExhausted(@Nonnull AtomicInteger sequence) {
		int current;
		do {
			current = sequence.get();
			if (current == Integer.MAX_VALUE) {
				return EXHAUSTED;
			}
		} while (!sequence.compareAndSet(current, current + 1));
		return current + 1;
	}

	/**
	 * Builds the refusal for a sequence {@link #nextValueOrExhausted(AtomicInteger)} reported as exhausted. Its public
	 * message names the identifier space and says what the operator can do: every sequence drawn this way is persisted
	 * with the collection or catalog whose identifiers it hands out and never reuses one, so a restart does not reset
	 * it, and only rebuilding that collection or catalog does.
	 *
	 * @param sequenceType type of the exhausted sequence
	 * @param catalogName  name of the catalog the sequence belongs to
	 * @param entityType   name of the entity collection the sequence belongs to, `null` for a catalog-wide sequence
	 * @return the exception to throw
	 */
	@Nonnull
	public static IdentifierOverflowException exhausted(
		@Nonnull SequenceType sequenceType,
		@Nonnull String catalogName,
		@Nullable String entityType
	) {
		final String collection = "entity collection `" + entityType + "` in catalog `" + catalogName + "`";
		final String rebuildCollection = "rebuild the collection: insert its entities into a new collection and " +
			"swap it in with `replaceCollection`.";
		final String privateRemedy = " has been handed out and the next value would wrap into the negative range. " +
			"The sequence is persisted as the last value handed out and values are never reused, so a restart does " +
			"not reset it - ";
		return switch (sequenceType) {
			case ENTITY -> new IdentifierOverflowException(
				"The primary key sequence of " + collection + " is exhausted: key " + Integer.MAX_VALUE +
					privateRemedy + "the collection must be rebuilt.",
				"The primary keys evitaDB generates for " + collection + " are exhausted. They are persisted " +
					"with the collection and never reused, so a restart does not help - rebuild the collection: " +
					"insert its entities into a new collection, where they get new primary keys, and swap it in " +
					"with `replaceCollection`."
			);
			case INDEX -> new IdentifierOverflowException(
				"The index primary key sequence of " + collection + " is exhausted: key " + Integer.MAX_VALUE +
					privateRemedy + "the collection must be rebuilt.",
				"The primary keys of the indexes of " + collection + " are exhausted - every index the collection " +
					"has ever created used one up. They are persisted with the collection and never reused, so a " +
					"restart does not help - " + rebuildCollection
			);
			case PRICE -> new IdentifierOverflowException(
				"The internal price id sequence of " + collection + " is exhausted: id " + Integer.MAX_VALUE +
					privateRemedy + "the collection must be rebuilt.",
				"The internal price ids of " + collection + " are exhausted - every price ever added to the " +
					"collection used one up. They are persisted with the collection and never reused, so a restart " +
					"does not help - " + rebuildCollection
			);
			case ENTITY_COLLECTION -> new IdentifierOverflowException(
				"The entity collection primary key sequence of catalog `" + catalogName + "` is exhausted: key " +
					Integer.MAX_VALUE + privateRemedy + "the catalog must be rebuilt.",
				"The primary keys of the entity collections of catalog `" + catalogName + "` are exhausted - every " +
					"collection ever created in the catalog used one up. They are persisted with the catalog and " +
					"never reused, so a restart does not help - rebuild the catalog: insert its data into a new " +
					"catalog and swap it in with `replaceCatalog`."
			);
		};
	}

	/*
		PRIVATE METHODS
	 */

	@Nonnull
	private AtomicInteger getOrCreateSequenceInternal(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nullable String entityType, @Nullable Integer initialValue) {
		final int theInitialValue = ofNullable(initialValue).orElse(0);
		final AtomicInteger sequence = this.intSequences.computeIfAbsent(
			new SequenceKey(catalog, sequenceType, entityType),
			sequenceKey -> new AtomicInteger(theInitialValue)
		);

		// spinning update - we can only fast forward pk sequence - never go back
		boolean valueNormalized;
		do {
			final int currentValue = sequence.get();
			if (currentValue < theInitialValue) {
				valueNormalized = sequence.compareAndSet(currentValue, theInitialValue);
			} else {
				valueNormalized = true;
			}
		} while (!valueNormalized);

		return sequence;
	}

	@Nonnull
	private AtomicLong getOrCreateSequenceInternal(@Nonnull String catalog, @Nonnull SequenceType sequenceType, @Nullable String entityType, @Nullable Long initialValue) {
		final long theInitialValue = ofNullable(initialValue).orElse(0L);
		final AtomicLong sequence = this.longSequences.computeIfAbsent(
			new SequenceKey(catalog, sequenceType, entityType),
			sequenceKey -> new AtomicLong(theInitialValue)
		);

		// spinning update - we can only fast forward pk sequence - never go back
		boolean valueNormalized;
		do {
			final long currentValue = sequence.get();
			if (currentValue < theInitialValue) {
				valueNormalized = sequence.compareAndSet(currentValue, theInitialValue);
			} else {
				valueNormalized = true;
			}
		} while (!valueNormalized);

		return sequence;
	}

}
