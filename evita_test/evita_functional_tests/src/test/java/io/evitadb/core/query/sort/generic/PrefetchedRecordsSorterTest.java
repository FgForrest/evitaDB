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

package io.evitadb.core.query.sort.generic;

import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.SharedBufferPool;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.EntityComparator;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.attribute.comparator.AbstractReferenceCompoundAttributeComparator;
import io.evitadb.core.query.sort.attribute.comparator.AttributeComparator;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;

import static io.evitadb.core.query.sort.utils.SortUtilsTest.asResult;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

/**
 * This test verifies {@link PrefetchedRecordsSorter} behaviour.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Tag(ENGINE)
@Tag(ORDER)
class PrefetchedRecordsSorterTest {
	/** Explicit type-level binding for fixtures without declared steps. */
	private static final UnaryOperator<String> TYPE_LEVEL_STRING_NORMALIZER =
		text -> (String) FilterIndex.getTypeLevelStringNormalizer().apply(text);

	private static final String ATTRIBUTE_NAME_FIRST = "first";
	private static final String ATTRIBUTE_NAME_SECOND = "second";

	private final EntityComparator TEST_COMPARATOR_FIRST = new AttributeComparator(
		ATTRIBUTE_NAME_FIRST, String.class, 0, null, OrderDirection.ASC
	, TYPE_LEVEL_STRING_NORMALIZER);
	private final EntityComparator TEST_COMPARATOR_SECOND = new AttributeComparator(
		ATTRIBUTE_NAME_SECOND, String.class, 0, null, OrderDirection.ASC
	, TYPE_LEVEL_STRING_NORMALIZER);
	private PrefetchedRecordsSorterWithContext entitySorter;

	private static List<ServerEntityDecorator> createMockEntities(int... expectedOrder) {
		final List<ServerEntityDecorator> result = new ArrayList<>(expectedOrder.length);
		for (int i = 0; i < expectedOrder.length; i++) {
			final ServerEntityDecorator mock = mock(ServerEntityDecorator.class);
			when(mock.getPrimaryKeyOrThrowException()).thenReturn(expectedOrder[i]);
			when(mock.getPrimaryKey()).thenReturn(expectedOrder[i]);
			when(mock.getAttribute(ATTRIBUTE_NAME_FIRST)).thenReturn(String.valueOf(Character.valueOf((char) (64 + i))));
			when(mock.getAttribute(ATTRIBUTE_NAME_SECOND)).thenReturn(null);
			result.add(mock);
		}

		final AtomicInteger index = new AtomicInteger();
		Stream.of(13, 0, 12).forEach(pk -> {
			final ServerEntityDecorator mock = mock(ServerEntityDecorator.class);
			when(mock.getPrimaryKeyOrThrowException()).thenReturn(pk);
			when(mock.getPrimaryKey()).thenReturn(pk);
			when(mock.getAttribute(ATTRIBUTE_NAME_FIRST)).thenReturn(null);
			when(mock.getAttribute(ATTRIBUTE_NAME_SECOND)).thenReturn(String.valueOf(Character.valueOf((char) (64 + index.getAndIncrement()))));
			result.add(mock);
		});
		result.sort(Comparator.comparing(EntityContract::getPrimaryKeyOrThrowException));
		return result;
	}

	@Nonnull
	private static Bitmap makeBitmap(int... recordIds) {
		return new BaseBitmap(recordIds);
	}

	/**
	 * Builds a mock execution that supplies every candidate body to the comparator.
	 */
	@BeforeEach
	void setUp() {
		final List<ServerEntityDecorator> mockEntities = createMockEntities(7, 2, 4, 1, 3, 8, 5, 9, 6);
		final Map<Integer, SealedEntity> mockEntitiesIndex = mockEntities.stream().collect(Collectors.toMap(EntityContract::getPrimaryKey, Function.identity()));
		final QueryPlanningContext planningContext = mock(QueryPlanningContext.class);
		final QueryExecutionContext executionContext = mock(QueryExecutionContext.class);
		when(planningContext.createExecutionContext()).thenReturn(executionContext);
		when(executionContext.hasPrefetchedEntitiesForSorting()).thenReturn(true);
		when(executionContext.translateEntity(any()))
			.thenAnswer(invocation -> ((EntityContract) invocation.getArgument(0)).getPrimaryKey());
		when(executionContext.translateToEntity(anyInt()))
			.thenAnswer(invocation -> mockEntitiesIndex.get(((Integer) invocation.getArgument(0))));
		doAnswer(invocation -> SharedBufferPool.INSTANCE.obtain()).when(executionContext).borrowBuffer();
		doNothing().when(executionContext).returnBuffer(any());

		this.entitySorter = new PrefetchedRecordsSorterWithContext(
			new PrefetchedRecordsSorter(
				this.TEST_COMPARATOR_FIRST
			),
			planningContext
		);
	}

	@Test
	void shouldReturnFullResultInExpectedOrderOnSmallData() {
		final QueryExecutionContext executionContext = this.entitySorter.context().createExecutionContext();
		assertArrayEquals(
			new int[]{2, 4, 1, 3},
			asResult(
				theArray -> this.entitySorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext, makeBitmap(1, 2, 3, 4),
						0, 100, 0, 0
					),
					theArray,
					null
				)
			)
		);
		assertArrayEquals(
			new int[]{1, 3},
			asResult(
				theArray -> this.entitySorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext,
						makeBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9),
						3, 5, 0, 0
					),
					theArray,
					null
				)
			)
		);
		assertArrayEquals(
			new int[]{7, 8, 9},
			asResult(
				theArray -> this.entitySorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext,
						makeBitmap(7, 8, 9),
						0, 3, 0, 0
					),
					theArray,
					null
				)
			)
		);
	}

	@Test
	void shouldNotLeakNonSortedEntitiesAcrossRepeatedSortAndSliceCallsOnSameComparatorInstance() {
		// AbstractReferenceCompoundAttributeComparator never overrode EntityComparator#prepareFor(int),
		// so its nonSortedEntities/memoizedValues survived across separate sortAndSlice calls that reuse
		// the same comparator instance (as happens when the query planner re-executes a plan for debug
		// verification). A later call with a smaller/empty candidate set would then see more "not found"
		// entities than candidates, driving entitiesCount negative and crashing entities.subList(0, ...).
		final SortableAttributeCompoundSchemaContract compoundSchema = mock(SortableAttributeCompoundSchemaContract.class);
		when(compoundSchema.getAttributeElements()).thenReturn(List.of());
		final ReferenceSchema referenceSchema = ReferenceSchema._internalBuild(
			"category", "category", false, Cardinality.ZERO_OR_ONE, null, false, null, null,
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
		final AbstractReferenceCompoundAttributeComparator comparator = new AbstractReferenceCompoundAttributeComparator(
			compoundSchema, referenceSchema, null, attributeName -> mock(AttributeSchemaContract.class),
				OrderDirection.ASC,
			AttributeNormalizationResolver.LEGACY_NFD.resolveCompoundComparatorNormalizer(
				referenceSchema.getName(), compoundSchema, attributeName -> mock(AttributeSchemaContract.class), null
			)
		) {
			// every entity is missing the reference we sort by, so every compare() call adds it to nonSortedEntities
			@Nonnull
			@Override
			protected Optional<ReferenceContract> pickReference(@Nonnull EntityContract entity) {
				return Optional.empty();
			}

			@Override
			public int compare(EntityContract o1, EntityContract o2) {
				getAndMemoizeValue(o1);
				getAndMemoizeValue(o2);
				return 0;
			}
		};
		final PrefetchedRecordsSorter sorter = new PrefetchedRecordsSorter(comparator);
		final QueryExecutionContext executionContext = this.entitySorter.context().createExecutionContext();

		// first call populates the comparator's nonSortedEntities with entities 1 and 2
		assertArrayEquals(
			new int[0],
			asResult(
				theArray -> sorter.sortAndSlice(
					new SortingContext(executionContext, makeBitmap(1, 2), 0, 100, 0, 0),
					theArray,
					null
				)
			)
		);

		// second call has an empty candidate set - must not crash even though the comparator instance
		// still carried stale non-sorted-entity state from the previous call before the fix
		assertArrayEquals(
			new int[0],
			asResult(
				theArray -> sorter.sortAndSlice(
					new SortingContext(executionContext, makeBitmap(), 0, 100, 0, 0),
					theArray,
					null
				)
			)
		);
	}

	@Test
	void shouldReturnSortedResultEvenForMissingData() {
		final int[] actual = new NestedContextSorter(
			this.entitySorter.context().createExecutionContext(),
			() -> "whatever",
			List.of(
				this.entitySorter.sorter()
			)
		).sortAndSlice(makeBitmap(0, 1, 2, 3, 4, 12, 13));

		assertArrayEquals(
			new int[]{2, 4, 1, 3, 0, 12, 13},
			actual
		);
	}

	@Test
	void shouldReturnSortedResultEvenForMissingDataWithAdditionalSorter() {
		final int[] actual = new NestedContextSorter(
			this.entitySorter.context().createExecutionContext(),
			() -> "whatever",
			List.of(
				this.entitySorter.sorter(),
				new PrefetchedRecordsSorter(
					this.TEST_COMPARATOR_SECOND
				)
			)
		).sortAndSlice(makeBitmap(0, 1, 2, 3, 4, 12, 13));

		assertArrayEquals(
			new int[]{2, 4, 1, 3, 13, 0, 12},
			actual
		);
	}

	@Test
	void shouldPrepareComparatorForUnsortedSelectionBeforeComparing() {
		final List<String> calls = new ArrayList<>();
		final EntityComparator delegate = this.TEST_COMPARATOR_FIRST;
		final EntityComparator recordingComparator = new EntityComparator() {
			@Override
			public void prepareFor(int entityCount) {
				calls.add("prepareFor");
				delegate.prepareFor(entityCount);
			}

			@Override
			public void prepareForSelection(
				@Nonnull Bitmap entityPrimaryKeys, @Nonnull QueryExecutionContext context
			) {
				calls.add("prepareForSelection " + Arrays.toString(entityPrimaryKeys.getArray()));
				delegate.prepareForSelection(entityPrimaryKeys, context);
			}

			@Nonnull
			@Override
			public Iterable<EntityContract> getNonSortedEntities() {
				return delegate.getNonSortedEntities();
			}

			@Override
			public int compare(EntityContract o1, EntityContract o2) {
				calls.add("compare");
				return delegate.compare(o1, o2);
			}
		};
		final QueryExecutionContext executionContext = this.entitySorter.context().createExecutionContext();

		final int[] sorted = asResult(
			theArray -> new PrefetchedRecordsSorter(recordingComparator).sortAndSlice(
				new SortingContext(executionContext, makeBitmap(1, 2, 3, 4), 0, 100, 0, 0),
				theArray,
				null
			)
		);

		assertArrayEquals(new int[]{2, 4, 1, 3}, sorted);
		// the comparator learns the whole selection once, after it is sized and before its first comparison
		assertEquals(
			List.of("prepareFor", "prepareForSelection [1, 2, 3, 4]", "compare"),
			calls.subList(0, 3)
		);
		assertEquals(1, calls.stream().filter(it -> it.startsWith("prepareForSelection")).count());
	}

	/**
	 * A prefetch that does not cover the whole selection leaves every candidate to the index stage.
	 */
	@Test
	@DisplayName("Passes all candidates on when the prefetch does not cover the selection")
	void shouldReturnIncomingContextUnchangedWhenPrefetchDoesNotCoverSelection() {
		final QueryExecutionContext executionContext = mock(QueryExecutionContext.class);
		when(executionContext.hasPrefetchedEntitiesForSorting()).thenReturn(false);
		final SortingContext sortingContext = new SortingContext(
			executionContext, makeBitmap(1, 2, 3, 4), 0, 100, 0, 0
		);
		final int[] result = {-1, -1, -1, -1};

		final SortingContext nextContext = this.entitySorter.sorter().sortAndSlice(sortingContext, result, null);

		assertSame(sortingContext, nextContext);
		assertArrayEquals(new int[]{-1, -1, -1, -1}, result);
	}

	private record PrefetchedRecordsSorterWithContext(
		@Nonnull PrefetchedRecordsSorter sorter,
		@Nonnull QueryPlanningContext context
	) {
	}

}
