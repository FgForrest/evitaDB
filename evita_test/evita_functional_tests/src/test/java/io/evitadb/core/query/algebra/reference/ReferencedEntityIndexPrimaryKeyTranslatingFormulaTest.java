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

package io.evitadb.core.query.algebra.reference;

import io.evitadb.api.exception.EntityCollectionRequiredException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.identity.FormulaKey;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

/**
 * Tests for {@link ReferencedEntityIndexPrimaryKeyTranslatingFormula} verifying computation,
 * memoization, cloning, hashing, cardinality estimation, and cost behaviour.
 *
 * @author evitaDB
 */
@DisplayName("ReferencedEntityIndexPrimaryKeyTranslatingFormula")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(REFERENCE)
class ReferencedEntityIndexPrimaryKeyTranslatingFormulaTest {

	private static final long[] TRANSACTIONAL_IDS = {42L};
	private static final long[] ALT_TRANSACTIONAL_IDS = {99L};
	private static final int WORST_CARDINALITY = 100;

	@Nested
	@DisplayName("Managed target capture")
	class ManagedTargetCaptureTest {

		/**
		 * Later writes in the same transaction leave the formula's captured target primary keys intact, including
		 * the merged view of a scope with an existing overlay.
		 */
		@Test
		@DisplayName("should ignore writes made after construction within a transaction")
		void shouldIgnoreWritesMadeAfterConstructionWhenInTransaction() {
			final GlobalEntityIndex liveIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.LIVE);
			final GlobalEntityIndex archivedIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.ARCHIVED);
			final ReferencedTypeEntityIndex typeIndex = createEmptyIndex();
			typeIndex.insertPrimaryKeyIfMissing(10, 1);
			typeIndex.insertPrimaryKeyIfMissing(20, 2);
			typeIndex.insertPrimaryKeyIfMissing(30, 3);

			try (Transaction transaction = new Transaction(typeIndex)) {
				transaction.setRollbackOnly();
				Transaction.executeInTransactionIfProvided(transaction, () -> {
					archivedIndex.insertPrimaryKeyIfMissing(2);
					final Formula formula = new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
						createReferenceSchema(true), "testTarget", true,
						(type, scope) -> Optional.of(scope == Scope.LIVE ? liveIndex : archivedIndex),
						typeIndex, new ConstantFormula(new ArrayBitmap(1, 2, 3)), null
					);
					liveIndex.insertPrimaryKeyIfMissing(1);
					archivedIndex.insertPrimaryKeyIfMissing(3);

					assertArrayEquals(new int[]{1}, liveIndex.getAllPrimaryKeys().getArray());
					assertArrayEquals(new int[]{2, 3}, archivedIndex.getAllPrimaryKeys().getArray());
					assertArrayEquals(new int[]{20}, formula.compute().getArray());
				});
			}
		}

		/**
		 * Managed target resolution reports its refusal before the type index can report its own.
		 */
		@Test
		@DisplayName("should report the managed target refusal before the type index refusal")
		void shouldReportManagedTargetRefusalBeforeTypeIndexRefusal() {
			final ReferencedTypeEntityIndex throwingIndex = ReferencedTypeEntityIndex.createThrowingStub(
				EntitySchema._internalBuild("testEntity"),
				new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, "testReference")
			);
			final EntityCollectionRequiredException missingCollection =
				new EntityCollectionRequiredException("Missing collection testTarget");

			assertSame(
				missingCollection,
				assertThrowsExactly(
					EntityCollectionRequiredException.class,
					() -> new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
						createReferenceSchema(true), "testTarget", true,
						(type, scope) -> { throw missingCollection; },
						throwingIndex, new ConstantFormula(new ArrayBitmap(1)), null
					)
				)
			);
		}
	}

	@Nested
	@DisplayName("Computation")
	class ComputationTest {

		@Test
		@DisplayName("should translate referenced entity PKs to index PKs without superset")
		void shouldTranslateReferencedEntityPksToIndexPksWithoutSuperset() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				// inner formula returns referenced entity PKs {1, 2}
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			final Bitmap result = formula.compute();

			// referenced entity PK 1 -> index PKs {10, 11}, PK 2 -> index PKs {20, 21}
			assertArrayEquals(new int[]{10, 11, 20, 21}, result.getArray());
		}

		@Test
		@DisplayName("should filter by superset when provided")
		void shouldFilterBySupersetWhenProvided() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			// superset only allows referenced entity PK 1 — PK 2 should be filtered out
			final Bitmap superSet = new BaseBitmap(1);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				superSet, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			final Bitmap result = formula.compute();

			// only PK 1 passes the superset filter -> index PKs {10, 11}
			assertArrayEquals(new int[]{10, 11}, result.getArray());
		}

		@Test
		@DisplayName("should apply expansion function before translation")
		void shouldApplyExpansionFunctionBeforeTranslation() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			// expansion function doubles each PK (maps 5 -> {1, 2})
			final UnaryOperator<Bitmap> expansion = bm -> new BaseBitmap(1, 2);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				expansion,
				// inner formula produces PK 5 (not in the index directly),
				// but expansion replaces it with {1, 2}
				new ConstantFormula(new ArrayBitmap(5))
			);

			final Bitmap result = formula.compute();

			// after expansion: {1, 2} -> index PKs {10, 11, 20, 21}
			assertArrayEquals(new int[]{10, 11, 20, 21}, result.getArray());
		}

		@Test
		@DisplayName("should return empty when superset eliminates all PKs")
		void shouldReturnEmptyWhenSupersetEliminatesAllPks() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			// superset contains PK 999 which doesn't match inner formula result {1, 2}
			final Bitmap superSet = new BaseBitmap(999);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				superSet, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			final Bitmap result = formula.compute();

			assertEquals(0, result.size());
		}
	}

	@Nested
	@DisplayName("Empty inputs")
	class EmptyInputsTest {

		/**
		 * An empty type index still captures the scope versions of the managed target, so its key matches an
		 * eagerly built formula. Its translation skips the union even when both scopes contribute keys.
		 *
		 * @param archivedScopeExists whether the archived scope contributes primary keys
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should skip the superset when the referenced type index is empty")
		void shouldSkipSupersetWhenReferencedTypeIndexIsEmpty(boolean archivedScopeExists) {
			final GlobalEntityIndex liveIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.LIVE);
			liveIndex.insertPrimaryKeyIfMissing(1);
			final GlobalEntityIndex archivedIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.ARCHIVED);
			archivedIndex.insertPrimaryKeyIfMissing(2);
			final Optional<GlobalEntityIndex> archivedScope = archivedScopeExists ?
				Optional.of(archivedIndex) : Optional.empty();
			final ReferencedTypeEntityIndex emptyIndex = createEmptyIndex();
			final Formula inner = new ConstantFormula(new ArrayBitmap(1));
			final Formula withEagerSuperset = createFormula(
				archivedScopeExists ? new BaseBitmap(1, 2) : new BaseBitmap(1),
				new long[]{liveIndex.getId(), archivedScopeExists ? archivedIndex.getId() : 0L},
				emptyIndex, 0, null, inner
			);

			try (
				final MockedStatic<PersistentRoaringBitmap> roaring =
					mockStatic(PersistentRoaringBitmap.class, CALLS_REAL_METHODS)
			) {
				final Formula formula = new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
					createReferenceSchema(true), "testTarget", true,
					(type, scope) -> scope == Scope.LIVE ? Optional.of(liveIndex) : archivedScope,
					emptyIndex, inner, null
				);

				assertEquals(withEagerSuperset.getKey(), formula.getKey());
				assertSame(EmptyBitmap.INSTANCE, formula.compute());
				roaring.verify(() -> PersistentRoaringBitmap.or(any(), any()), never());
			}
		}

		/**
		 * A zero estimate leaves a later transaction-local partition visible to the translation.
		 */
		@Test
		@DisplayName("should translate a partition added after an empty estimate")
		void shouldTranslatePartitionAddedAfterEmptyEstimate() {
			final ReferencedTypeEntityIndex typeIndex = createEmptyIndex();
			try (Transaction transaction = new Transaction(typeIndex)) {
				transaction.setRollbackOnly();
				Transaction.executeInTransactionIfProvided(transaction, () -> {
					final Formula formula = new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
						createReferenceSchema(false), "testTarget", false,
						(type, scope) -> Optional.empty(), typeIndex, new ConstantFormula(new ArrayBitmap(1)), null
					);
					assertEquals(0, formula.getEstimatedCardinality());
					typeIndex.insertPrimaryKeyIfMissing(10, 1);

					assertEquals(1, typeIndex.size());
					assertArrayEquals(new int[]{10}, formula.compute().getArray());
				});
			}
		}

		@Test
		@DisplayName("should return EmptyBitmap when inner formula produces empty result")
		void shouldReturnEmptyBitmapWhenInnerFormulaProducesEmptyResult() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				EmptyFormula.INSTANCE
			);

			final Bitmap result = formula.compute();

			assertSame(EmptyBitmap.INSTANCE, result);
		}

		@Test
		@DisplayName("should return EmptyBitmap when expansion function returns empty")
		void shouldReturnEmptyBitmapWhenExpansionFunctionReturnsEmpty() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final UnaryOperator<Bitmap> emptyExpansion = bm -> EmptyBitmap.INSTANCE;
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				emptyExpansion,
				new ConstantFormula(new ArrayBitmap(1))
			);

			final Bitmap result = formula.compute();

			assertSame(EmptyBitmap.INSTANCE, result);
		}
	}

	@Nested
	@DisplayName("Cloning")
	class CloningTest {

		@Test
		@DisplayName("should preserve index and cardinality in clone with new inner formula")
		void shouldPreserveIndexAndCardinalityInCloneWithNewInnerFormula() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula original = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				new ConstantFormula(new ArrayBitmap(1))
			);

			final Formula clone = original.getCloneWithInnerFormulas(
				new ConstantFormula(new ArrayBitmap(2))
			);

			assertInstanceOf(ReferencedEntityIndexPrimaryKeyTranslatingFormula.class, clone);
			// clone should use the new inner formula — PK 2 -> index PKs {20, 21}
			assertArrayEquals(new int[]{20, 21}, clone.compute().getArray());
			assertEquals(WORST_CARDINALITY, clone.getEstimatedCardinality());
		}

		@Test
		@DisplayName("should preserve superset in clone")
		void shouldPreserveSupersetInClone() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final Bitmap superSet = new BaseBitmap(2);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula original = createFormula(
				superSet, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(),
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			final Formula clone = original.getCloneWithInnerFormulas(
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			// superset {2} should still filter, so only PK 2 -> {20, 21}
			assertArrayEquals(new int[]{20, 21}, clone.compute().getArray());
		}
	}

	/**
	 * Equal detached keys for equal semantic inputs.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Key determinism")
	class KeyDeterminismTest {

		/**
		 * A clone may evaluate the superset before its original. Both derive the same cache key as a formula
		 * constructed with the already combined bitmap, and estimates leave the union unevaluated.
		 */
		@Test
		@DisplayName("should preserve the key and result when a clone computes the superset first")
		void shouldPreserveKeyAndResultWhenCloneComputesSupersetFirst() {
			final GlobalEntityIndex liveIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.LIVE);
			liveIndex.insertPrimaryKeyIfMissing(1);
			final GlobalEntityIndex archivedIndex = GlobalEntityIndex.createEmptyIndex("testTarget", Scope.ARCHIVED);
			archivedIndex.insertPrimaryKeyIfMissing(2);
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final Formula inner = new ConstantFormula(new ArrayBitmap(1, 2, 3));
			final Formula withEagerSuperset = createFormula(
				new BaseBitmap(1, 2), new long[]{liveIndex.getId(), archivedIndex.getId()}, index, index.size(),
				null, inner
			);

			try (
				final MockedStatic<PersistentRoaringBitmap> roaring =
					mockStatic(PersistentRoaringBitmap.class, CALLS_REAL_METHODS)
			) {
				final Formula formula = new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
					createReferenceSchema(true), "testTarget", true,
					(type, scope) -> Optional.of(scope == Scope.LIVE ? liveIndex : archivedIndex),
					index, inner, null
				);
				final FormulaKey keyBeforeCompute = formula.getKey();
				final Formula clone = formula.getCloneWithInnerFormulas(inner);

				assertEquals(withEagerSuperset.getKey(), keyBeforeCompute);
				assertEquals(keyBeforeCompute, clone.getKey());
				assertEquals(withEagerSuperset.getEstimatedCardinality(), formula.getEstimatedCardinality());
				assertEquals(withEagerSuperset.getEstimatedCost(), formula.getEstimatedCost());
				assertEquals(withEagerSuperset.getCost(), formula.getCost());
				roaring.verify(() -> PersistentRoaringBitmap.or(any(), any()), never());

				final int[] expectedResult = {10, 11, 20, 21};
				assertArrayEquals(expectedResult, withEagerSuperset.compute().getArray());
				assertArrayEquals(expectedResult, clone.compute().getArray());
				assertArrayEquals(expectedResult, formula.compute().getArray());
				assertEquals(keyBeforeCompute, formula.getKey());
				assertEquals(keyBeforeCompute, clone.getKey());
				roaring.verify(() -> PersistentRoaringBitmap.or(any(), any()));
			}
		}

		/** Verifies the corresponding detached key contract. */
		@Test
		@DisplayName("should produce identical key for identically constructed formulas")
		void shouldProduceIdenticalKeyForIdenticallyConstructedFormulas() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaA = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null,
				new ConstantFormula(new ArrayBitmap(1, 2))
			);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaB = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null,
				new ConstantFormula(new ArrayBitmap(1, 2))
			);

			assertEquals(formulaA.getKey(), formulaB.getKey());
			assertEquals(
				formulaA.getKey().getHash64(),
				formulaB.getKey().getHash64()
			);
		}
	}

	/**
	 * Sensitivity to every semantic input outside the formula children.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Key sensitivity")
	class KeySensitivityTest {

		/** Verifies the corresponding detached key contract. */
		@Test
		@DisplayName("should produce different key for different transactional IDs")
		void shouldProduceDifferentKeyForDifferentTransactionalIds() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final Formula inner = new ConstantFormula(new ArrayBitmap(1));
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaA = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null, inner
			);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaB = createFormula(
				null, ALT_TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null, inner
			);

			assertNotEquals(formulaA.getKey(), formulaB.getKey());
		}

		/** Verifies the corresponding detached key contract. */
		@Test
		@DisplayName("should produce different key when empty vs non-empty transactional IDs")
		void shouldProduceDifferentKeyWhenEmptyVsNonEmptyTransactionalIds() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final Formula inner = new ConstantFormula(new ArrayBitmap(1));
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaA = createFormula(
				null, ArrayUtils.EMPTY_LONG_ARRAY, index, WORST_CARDINALITY,
				null, inner
			);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaB = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null, inner
			);

			assertNotEquals(formulaA.getKey(), formulaB.getKey());
		}

		/** Verifies the corresponding detached key contract. */
		@Test
		@DisplayName("should produce different key for different inner formulas")
		void shouldProduceDifferentKeyForDifferentInnerFormulas() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaA = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null,
				new ConstantFormula(new ArrayBitmap(1))
			);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formulaB = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				null,
				new ConstantFormula(new ArrayBitmap(999))
			);

			assertNotEquals(formulaA.getKey(), formulaB.getKey());
		}
	}

	/**
	 * Producer versions and expansion have independent identity roles.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Translation identity boundaries")
	class TranslationIdentityTest {
		/** The absent index token must not collide with a legal minus-one producer version. */
		@Test
		@DisplayName("Absent scope indexes remain distinct from producer id minus one")
		void shouldDistinguishAbsentScopeFromMinusOneProducerId() {
			final ReferencedTypeEntityIndex index =
				ReferencedEntityIndexPrimaryKeyTranslatingFormulaIdentityFixture.index();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula absent =
				ReferencedEntityIndexPrimaryKeyTranslatingFormulaIdentityFixture.managed(index, false);
			final long[] minusOne = new long[Scope.values().length];
			Arrays.fill(minusOne, -1L);
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula legal =
				ReferencedEntityIndexPrimaryKeyTranslatingFormulaIdentityFixture.internal(minusOne, index, null);
			assertNotEquals(absent.getKey(), legal.getKey());
			assertNotEquals(absent.getKey().getHash64(), legal.getKey().getHash64());
			assertEquals(absent.getKey(), absent.getCloneWithInnerFormulas(absent.getInnerFormulas()).getKey());
		}

		/** Function objects have no detached value form, even for an identity function. */
		@Test
		@DisplayName("Expansion functions make original and clone instance unique")
		void shouldKeepExpansionFunctionsOpaque() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final UnaryOperator<Bitmap> expansion = UnaryOperator.identity();
			final Formula child = new ConstantFormula(new BaseBitmap(1));
			final Formula plain = createFormula(null, TRANSACTIONAL_IDS, index, 1, null, child);
			final Formula opaque = createFormula(null, TRANSACTIONAL_IDS, index, 1, expansion, child);
			assertNotEquals(plain.getKey(), opaque.getKey());
			assertNotEquals(opaque.getKey(), opaque.getCloneWithInnerFormulas(child).getKey());
			assertEquals(plain.getKey(), plain.getCloneWithInnerFormulas(child).getKey());
			assertArrayEquals(new int[]{10, 11}, plain.compute().getArray());
			assertArrayEquals(plain.compute().getArray(), opaque.compute().getArray());
		}
	}

	@Nested
	@DisplayName("Cardinality estimate")
	class CardinalityEstimateTest {

		@Test
		@DisplayName("should return worst cardinality passed in constructor")
		void shouldReturnWorstCardinalityPassedInConstructor() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, 500,
				UnaryOperator.identity(),
				new ConstantFormula(new ArrayBitmap(1))
			);

			assertEquals(500, formula.getEstimatedCardinality());
		}

		@Test
		@DisplayName("should return zero worst cardinality when set to zero")
		void shouldReturnZeroWorstCardinalityWhenSetToZero() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, 0,
				UnaryOperator.identity(),
				EmptyFormula.INSTANCE
			);

			assertEquals(0, formula.getEstimatedCardinality());
		}
	}

	@Nested
	@DisplayName("Inner formulas")
	class InnerFormulasTest {

		@Test
		@DisplayName("should expose the single inner formula")
		void shouldExposeSingleInnerFormula() {
			final ReferencedTypeEntityIndex index = createPopulatedIndex();
			final Formula inner = new ConstantFormula(new ArrayBitmap(1, 2));
			final ReferencedEntityIndexPrimaryKeyTranslatingFormula formula = createFormula(
				null, TRANSACTIONAL_IDS, index, WORST_CARDINALITY,
				UnaryOperator.identity(), inner
			);

			final Formula[] innerFormulas = formula.getInnerFormulas();

			assertEquals(1, innerFormulas.length);
			assertSame(inner, innerFormulas[0]);
		}
	}

	/**
	 * Creates a {@link ReferencedTypeEntityIndex} populated with test data. The index maps:
	 *
	 * - referenced entity PK 1 -> index PKs {10, 11}
	 * - referenced entity PK 2 -> index PKs {20, 21}
	 * - referenced entity PK 3 -> index PK {30}
	 *
	 * @return populated index instance
	 */
	@Nonnull
	private static ReferencedTypeEntityIndex createPopulatedIndex() {
		final ReferencedTypeEntityIndex index = createEmptyIndex();
		// insert index PK 10 pointing to referenced entity PK 1
		index.insertPrimaryKeyIfMissing(10, 1);
		// insert index PK 11 also pointing to referenced entity PK 1
		index.insertPrimaryKeyIfMissing(11, 1);
		// insert index PK 20 pointing to referenced entity PK 2
		index.insertPrimaryKeyIfMissing(20, 2);
		// insert index PK 21 also pointing to referenced entity PK 2
		index.insertPrimaryKeyIfMissing(21, 2);
		// insert index PK 30 pointing to referenced entity PK 3
		index.insertPrimaryKeyIfMissing(30, 3);
		return index;
	}

	/**
	 * Creates the type index for the fixture's owner and reference.
	 *
	 * @return empty referenced type index
	 */
	@Nonnull
	private static ReferencedTypeEntityIndex createEmptyIndex() {
		return new ReferencedTypeEntityIndex(
			1, "testEntity",
			new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, Scope.LIVE, "testReference")
		);
	}

	/**
	 * Creates the reference schema supplied to the public formula constructor.
	 *
	 * @param managed whether evitaDB manages the target entity type
	 * @return the fixture's reference schema
	 */
	@Nonnull
	private static ReferenceSchema createReferenceSchema(boolean managed) {
		return ReferenceSchema._internalBuild(
			"testReference", "testTarget", managed, Cardinality.ZERO_OR_MORE, null, false, null, null,
			null, ReferenceSchema.DEFAULT_SEARCHABLE_THROUGH_WEIGHT
		);
	}

	/**
	 * Creates a {@link ReferencedEntityIndexPrimaryKeyTranslatingFormula} using the package-private
	 * constructor, which allows direct control over all parameters without requiring complex
	 * schema and scope setup.
	 *
	 * @param referencedEntitySuperSet optional superset bitmap to restrict the translation
	 * @param transactionalIds         global index versions recorded in the detached identity
	 * @param index                    target index for the translation
	 * @param worstCardinality         worst-case cardinality estimate
	 * @param expansionFunction        function applied to inner result before translation
	 * @param innerFormula             inner formula producing referenced entity PKs
	 * @return new formula instance
	 */
	@Nonnull
	private static ReferencedEntityIndexPrimaryKeyTranslatingFormula createFormula(
		@Nullable Bitmap referencedEntitySuperSet,
		@Nonnull long[] transactionalIds,
		@Nonnull ReferencedTypeEntityIndex index,
		int worstCardinality,
		@Nullable UnaryOperator<Bitmap> expansionFunction,
		@Nonnull Formula innerFormula
	) {
		return new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
			referencedEntitySuperSet == null ? null : () -> referencedEntitySuperSet,
			transactionalIds, index,
			worstCardinality, expansionFunction, innerFormula
		);
	}

}
