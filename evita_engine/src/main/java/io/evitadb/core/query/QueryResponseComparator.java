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

package io.evitadb.core.query;

import io.evitadb.api.proxy.WithEntityContract;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.EvitaResponseExtraResult;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataKey;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataValue;
import io.evitadb.api.requestResponse.data.AttributesContract;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.EntityClassifierWithParent;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.extraResult.*;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.FacetStatistics;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.PlainChunk;
import io.evitadb.dataType.StripList;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;


/**
 * Compares materialized verification results. The API's `differsFrom` methods compare entity and reference content.
 * This comparator also checks fetch availability, traverses fetched nested bodies and compares chunk metadata and
 * non-telemetry extra results.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
final class QueryResponseComparator {
	/** Utility class. */
	private QueryResponseComparator() {
	}

	/**
	 * Compares page identity, pagination and order, then materialized bodies and all non-telemetry extra results.
	 *
	 * @param first the materialized response from the preferred execution path
	 * @param second the materialized response to verify against the preferred path
	 * @return true when page structure, ordered content and non-telemetry extra results match
	 */
	static boolean matches(@Nonnull EvitaResponse<?> first, @Nonnull EvitaResponse<?> second) {
		if (first.getClass() != second.getClass() || !first.getRecordPage().equals(second.getRecordPage()) ||
			!Arrays.equals(first.getPrimaryKeys(), second.getPrimaryKeys()) ||
			!sameContent(first.getRecordData(), second.getRecordData())) {
			return false;
		}
		for (final Class<? extends EvitaResponseExtraResult> type : second.getExtraResultTypes()) {
			if (type != QueryTelemetry.class && !first.getExtraResultTypes().contains(type)) return false;
		}
		for (final Map.Entry<Class<? extends EvitaResponseExtraResult>, EvitaResponseExtraResult> entry :
			first.getExtraResults().entrySet()) {
			if (entry.getKey() != QueryTelemetry.class &&
				!sameContent(entry.getValue(), second.getExtraResult(entry.getKey()))) return false;
		}
		return true;
	}

	/**
	 * Compares reference chunk metadata as well as ordered rows, including nested referenced and group bodies.
	 *
	 * @param first the entity projection supplying reference names and chunks
	 * @param second the entity projection whose corresponding reference chunks are compared
	 * @return true when reference names, chunk metadata and ordered materialized reference bodies match
	 */
	private static boolean sameReferences(@Nonnull EntityContract first, @Nonnull EntityContract second) {
		if (!first.getReferenceNames().equals(second.getReferenceNames())) return false;
		for (final String name : first.getReferenceNames()) {
			final DataChunk<ReferenceContract> left = first.getReferenceChunk(name);
			final DataChunk<ReferenceContract> right = second.getReferenceChunk(name);
			if (!sameChunkMetadata(left, right) || !sameContent(left.getData(), right.getData())) return false;
		}
		return true;
	}

	/**
	 * Compares named-only sets which the server deliberately omits from the ordinary reference view.
	 *
	 * @param first the entity whose server-side named reference sets are inspected when available
	 * @param second the entity to compare, treating absent server-side sets as an empty map
	 * @return true when both named reference maps have matching materialized content
	 */
	private static boolean sameNamedReferences(@Nonnull EntityContract first, @Nonnull EntityContract second) {
		final Map<?, ?> left = first instanceof ServerEntityDecorator entity ? entity.getNamedReferenceSets() : null;
		final Map<?, ?> right = second instanceof ServerEntityDecorator entity ? entity.getNamedReferenceSets() : null;
		return sameContent(left == null ? Map.of() : left, right == null ? Map.of() : right);
	}

	/**
	 * Checks that both projections expose the keys the API comparison will look up.
	 *
	 * @param <K> the identity key type used for lookup
	 * @param <V> the materialized value type
	 * @param first the materialized values in the first projection
	 * @param second the materialized values in the second projection
	 * @param key the function extracting the unique identity key of each materialized value
	 * @return true when both projections expose the same keys
	 */
	private static <K, V> boolean sameKeys(
		@Nonnull Collection<V> first, @Nonnull Collection<V> second, @Nonnull Function<V, K> key
	) {
		final int size = first.size();
		if (size != second.size()) return false;
		if (first.isEmpty()) return true;
		final Set<K> firstKeys = CollectionUtils.createHashSet(size);
		for (final V value : first) {
			firstKeys.add(key.apply(value));
		}
		final Set<K> secondKeys = CollectionUtils.createHashSet(size);
		for (final V value : second) {
			secondKeys.add(key.apply(value));
		}
		return firstKeys.equals(secondKeys);
	}

	/**
	 * Checks attribute availability and the keys exposed by both projections before any attribute lookup.
	 *
	 * @param first the projection whose attribute availability and materialized values are inspected
	 * @param second the projection required to have matching availability and attribute keys
	 * @return true when availability and exposed attribute keys match
	 */
	private static boolean sameAttributeKeys(
		@Nonnull AttributesContract<?> first, @Nonnull AttributesContract<?> second
	) {
		return first.attributesAvailable() == second.attributesAvailable() && (!first.attributesAvailable() ||
			sameKeys(first.getAttributeValues(), second.getAttributeValues(), AttributeValue::key));
	}

	/**
	 * Indexes fetched associated data by key and drop status, which the API's value comparison omits.
	 *
	 * @param entity the entity projection with associated data available
	 * @return the drop status of each materialized key, including tombstones exposed by undecorated entities
	 */
	@Nonnull
	private static Map<AssociatedDataKey, Boolean> associatedDataKeys(@Nonnull EntityContract entity) {
		final Collection<AssociatedDataValue> values = entity.getAssociatedDataValues();
		final Map<AssociatedDataKey, Boolean> keys = CollectionUtils.createHashMap(values.size());
		for (final AssociatedDataValue value : values) {
			final AssociatedDataKey key = value.key();
			final boolean dropped = value.dropped();
			final Boolean previous = keys.putIfAbsent(key, dropped);
			if (previous != null) {
				throw new IllegalStateException(
					"Duplicate key %s (attempted merging values %s and %s)".formatted(key, previous, dropped)
				);
			}
		}
		return keys;
	}

	/**
	 * Compares chunk metadata independently of rows; unpaged PlainChunk deliberately has identity equality.
	 *
	 * @param first the chunk supplying concrete type, total count and pagination metadata
	 * @param second the chunk whose metadata is compared independently of its rows
	 * @return true when chunk types, total counts and type-specific pagination values match
	 */
	private static boolean sameChunkMetadata(@Nonnull DataChunk<?> first, @Nonnull DataChunk<?> second) {
		if (first.getClass() != second.getClass() || first.getTotalRecordCount() != second.getTotalRecordCount()) {
			return false;
		}
		return switch (first) {
			case PaginatedList<?> page -> {
				final PaginatedList<?> other = (PaginatedList<?>) second;
				yield page.getPageNumber() == other.getPageNumber() && page.getPageSize() == other.getPageSize() &&
					page.getLastPageNumber() == other.getLastPageNumber();
			}
			case StripList<?> strip -> {
				final StripList<?> other = (StripList<?>) second;
				yield strip.getOffset() == other.getOffset() && strip.getLimit() == other.getLimit();
			}
			case PlainChunk<?> ignored -> true;
		};
	}

	/**
	 * Walks the API's materialized content containers; scalar values retain their API equality semantics.
	 *
	 * @param first the materialized content to traverse, or null for an absent value
	 * @param second the content to compare recursively, or null for an absent value
	 * @return true for the same instance, two nulls or recursively matching content; false otherwise
	 */
	private static boolean sameContent(@Nullable Object first, @Nullable Object second) {
		if (first == second) return true;
		if (first == null || second == null) return false;
		if (first instanceof WithEntityContract a && second instanceof WithEntityContract b) {
			return sameContent(a.entity(), b.entity());
		}
		if (first instanceof EntityContract a && second instanceof EntityContract b) {
			// Compare the reference chunks before delegation to guard the API's row and attribute lookups.
			return a.getScope() == b.getScope() && a.getAllLocales().equals(b.getAllLocales()) &&
				sameAttributeKeys(a, b) && a.associatedDataAvailable() == b.associatedDataAvailable() &&
				(!a.associatedDataAvailable() || associatedDataKeys(a).equals(associatedDataKeys(b))) &&
				a.pricesAvailable() == b.pricesAvailable() &&
				(!a.pricesAvailable() || sameKeys(a.getPrices(), b.getPrices(), PriceContract::priceKey)) &&
				a.referencesAvailable() == b.referencesAvailable() &&
				(!a.referencesAvailable() || sameReferences(a, b)) &&
				!a.differsFrom(b) &&
				(!a.parentAvailable() ||
					sameContent(a.getParentEntity().orElse(null), b.getParentEntity().orElse(null))) &&
				sameNamedReferences(a, b);
		}
		if (first instanceof EntityClassifierWithParent a && second instanceof EntityClassifierWithParent b) {
			return a.equals(b) && sameContent(a.getParentEntity().orElse(null), b.getParentEntity().orElse(null));
		}
		if (first instanceof ReferenceContract a && second instanceof ReferenceContract b) {
			return sameAttributeKeys(a, b) && !a.differsFrom(b) &&
				sameContent(a.getReferencedEntity().orElse(null), b.getReferencedEntity().orElse(null)) &&
				sameContent(a.getGroupEntity().orElse(null), b.getGroupEntity().orElse(null));
		}
		if (first instanceof DataChunk<?> a && second instanceof DataChunk<?> b) {
			return sameChunkMetadata(a, b) && sameContent(a.getData(), b.getData());
		}

		if (first instanceof Hierarchy a && second instanceof Hierarchy b) {
			return sameContent(a.getSelfHierarchy(), b.getSelfHierarchy()) &&
				sameContent(a.getReferenceHierarchies(), b.getReferenceHierarchies());
		}
		if (first instanceof Hierarchy.LevelInfo a && second instanceof Hierarchy.LevelInfo b) {
			return a.requested() == b.requested() && Objects.equals(a.queriedEntityCount(), b.queriedEntityCount()) &&
				Objects.equals(a.childrenCount(), b.childrenCount()) && sameContent(a.entity(), b.entity()) &&
				sameContent(a.children(), b.children());
		}
		if (first instanceof ReferenceSummary a && second instanceof ReferenceSummary b) {
			if (!a.equals(b)) return false;
			for (final ReferenceGroupStatistics group : a.getReferenceStatistics()) {
				final ReferenceGroupStatistics other = group.getGroupEntity() == null ?
					b.getReferenceGroupStatistics(group.getReferenceName()) :
					b.getReferenceGroupStatistics(group.getReferenceName(),
						group.getGroupEntity().getPrimaryKeyOrThrowException());
				if (!sameContent(group, other)) return false;
			}
			return true;
		}
		if (first instanceof ReferenceGroupStatistics a && second instanceof ReferenceGroupStatistics b) {
			return a.equals(b) && sameContent(a.getGroupEntity(), b.getGroupEntity()) &&
				sameContent(a.getFacetStatistics(), b.getFacetStatistics()) &&
				sameContent(a.getHistogramStatistics(), b.getHistogramStatistics());
		}
		if (first instanceof FacetStatistics a && second instanceof FacetStatistics b) {
			return a.equals(b) && sameContent(a.getFacetEntity(), b.getFacetEntity());
		}
		if (first instanceof AttributeHistogram a && second instanceof AttributeHistogram b) {
			return sameContent(a.getHistograms(), b.getHistograms());
		}
		if (first instanceof HistogramContract a && second instanceof HistogramContract b) {
			return a.getMin().equals(b.getMin()) && a.getMax().equals(b.getMax()) &&
				a.getOverallCount() == b.getOverallCount() && Arrays.equals(a.getBuckets(), b.getBuckets()) &&
				sameContent(a.getMinReferencedEntity().orElse(null), b.getMinReferencedEntity().orElse(null)) &&
				sameContent(a.getMaxReferencedEntity().orElse(null), b.getMaxReferencedEntity().orElse(null));
		}
		if (first instanceof Map<?, ?> a && second instanceof Map<?, ?> b) {
			if (!a.keySet().equals(b.keySet())) return false;
			for (final Map.Entry<?, ?> entry : a.entrySet()) {
				if (!sameContent(entry.getValue(), b.get(entry.getKey()))) return false;
			}
			return true;
		}
		if (first instanceof Collection<?> a && second instanceof Collection<?> b) {
			if (a.size() != b.size()) return false;
			final Iterator<?> other = b.iterator();
			for (final Object item : a) {
				if (!sameContent(item, other.next())) return false;
			}
			return true;
		}
		return first.equals(second);
	}
}
