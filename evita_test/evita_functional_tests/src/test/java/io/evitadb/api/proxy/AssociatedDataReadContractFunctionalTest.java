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

package io.evitadb.api.proxy;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.requestResponse.data.annotation.AssociatedDataRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaEditor;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.Entities;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.associatedDataContentAll;
import static io.evitadb.api.query.QueryConstraints.dataInLocales;
import static io.evitadb.api.query.QueryConstraints.dataInLocalesAll;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies what a custom read contract returns for associated data: the same stored value in every return type the
 * user documentation offers, and the difference between a value that is not set and a value that was not fetched.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Associated data read through a custom contract")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
class AssociatedDataReadContractFunctionalTest {
	private static final String DATA_SET = "associatedDataReadContract";
	private static final String CAPACITY = "capacity";
	private static final String VOLUME = "volume";
	private static final String NOTES = "notes";
	private static final String DIMENSION = "dimension";
	private static final String WARRANTY = "warranty";
	private static final String MANUALS = "manuals";
	private static final String PACKAGING = "packaging";
	/**
	 * Product with a value in every associated data.
	 */
	private static final int FILLED_PRODUCT = 1;
	/**
	 * Product that has no associated data set.
	 */
	private static final int BLANK_PRODUCT = 2;

	/**
	 * Stores one product with all associated data and one with none.
	 *
	 * @param evita the evitaDB instance
	 * @return empty carrier, the tests know the stored values
	 */
	@DataSet(DATA_SET)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH, Locale.GERMAN)
				.withAssociatedData(CAPACITY, Integer.class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData("status", String.class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData("fragile", Boolean.class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData(VOLUME, Long.class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData(NOTES, String[].class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData(DIMENSION, Dimension.class, AssociatedDataSchemaEditor::nullable)
				.withAssociatedData("condition", String.class, whichIs -> whichIs.localized().nullable())
				.withAssociatedData(WARRANTY, String.class, whichIs -> whichIs.localized().nullable())
				.withAssociatedData(MANUALS, String[].class, whichIs -> whichIs.localized().nullable())
				.withAssociatedData(PACKAGING, Dimension.class, whichIs -> whichIs.localized().nullable())
				.updateVia(session);
			session.createNewEntity(Entities.PRODUCT, FILLED_PRODUCT)
				.setAssociatedData(CAPACITY, 4)
				.setAssociatedData("status", Status.AVAILABLE.name())
				.setAssociatedData("fragile", true)
				.setAssociatedData(VOLUME, 8L)
				.setAssociatedData(NOTES, new String[]{"fragile", "heavy"})
				.setAssociatedData(DIMENSION, new Dimension("width", 10))
				.setAssociatedData("condition", Locale.GERMAN, Status.AVAILABLE.name())
				.setAssociatedData(WARRANTY, Locale.ENGLISH, "2 years")
				.setAssociatedData(WARRANTY, Locale.GERMAN, "2 Jahre")
				.setAssociatedData(MANUALS, Locale.ENGLISH, new String[]{"assembly", "care"})
				.setAssociatedData(MANUALS, Locale.GERMAN, new String[]{"Aufbau", "Pflege"})
				.setAssociatedData(PACKAGING, Locale.ENGLISH, new Dimension("box", 1))
				.setAssociatedData(PACKAGING, Locale.GERMAN, new Dimension("Karton", 2))
				.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, BLANK_PRODUCT).upsertVia(session);
		});
		return new DataCarrier();
	}

	/**
	 * Loads a product as the given contract.
	 *
	 * @param session      the session to read in
	 * @param contractType the custom contract
	 * @param primaryKey   the primary key of the product
	 * @param content      the content to fetch
	 * @param <T>          type of the contract
	 * @return the product
	 */
	@Nonnull
	private static <T extends Serializable> T fetch(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<T> contractType,
		int primaryKey,
		@Nonnull EntityContentRequire... content
	) {
		return session.getEntity(contractType, primaryKey, content).orElseThrow();
	}

	@Nested
	@DisplayName("Value set and fetched")
	class FetchedValueTest {

		/**
		 * All forms of array associated data must carry the same items, and the optional forms the same value.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the same value in every documented return type")
		@UseDataSet(DATA_SET)
		void shouldReturnSameValueWhenReadInEveryDocumentedReturnType(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT, associatedDataContentAll()
			);

			assertArrayEquals(new String[]{"fragile", "heavy"}, product.getNotes());
			assertEquals(List.of("fragile", "heavy"), List.copyOf(product.getNotesAsCollection()));
			assertEquals(List.of("fragile", "heavy"), product.getNotesAsListOrThrow());
			assertEquals(Set.of("fragile", "heavy"), product.getNotesAsSetOrThrow());
			assertArrayEquals(new String[]{"fragile", "heavy"}, product.getNotesAsArrayIfPresent().orElseThrow());
			assertEquals(List.of("fragile", "heavy"), List.copyOf(product.getNotesIfPresentOrThrow().orElseThrow()));
			assertEquals(OptionalInt.of(4), product.getCapacityIfPresent());
			assertEquals(OptionalLong.of(8L), product.getVolumeIfPresent());
			assertEquals(new Dimension("width", 10), product.getDimension());
			assertEquals(Optional.of(new Dimension("width", 10)), product.getDimensionIfPresent());
		}

		/**
		 * Interface methods and records read the enum stored by name.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Reads the stored enum in plain and optional form")
		@UseDataSet(DATA_SET)
		void shouldReadEnumWhenAssociatedDataStoresItsName(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT, associatedDataContentAll()
			);
			final AssociatedDataRecord record = fetch(
				session, AssociatedDataRecord.class, FILLED_PRODUCT, associatedDataContentAll()
			);
			assertAll(
				() -> assertEquals(Status.AVAILABLE, product.getStatus()),
				() -> assertEquals(Optional.of(Status.AVAILABLE), product.getStatusIfPresent()),
				() -> assertEquals(Status.AVAILABLE, record.status())
			);
		}

		/**
		 * The requested numeric type may differ from the stored type.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Converts numbers to the requested type")
		@UseDataSet(DATA_SET)
		void shouldConvertNumberWhenAssociatedDataHasAnotherNumericType(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT, associatedDataContentAll()
			);
			assertAll(
				() -> assertEquals(4L, product.getCapacityAsLong()),
				() -> assertEquals(OptionalLong.of(4L), product.getCapacityAsOptionalLong())
			);
		}

	}

	@Nested
	@DisplayName("Value not set")
	class MissingValueTest {

		/**
		 * The associated data were fetched, so even the methods declaring the exception must answer.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when the associated data were fetched but are not set")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenAssociatedDataAreNotSet(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, BLANK_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.ENGLISH)
			);

			assertNull(product.getNotes());
			assertEquals(List.of(), product.getNotesAsListOrThrow());
			assertEquals(Set.of(), product.getNotesAsSetOrThrow());
			assertEquals(Optional.empty(), product.getNotesIfPresentOrThrow());
			assertEquals(OptionalInt.empty(), product.getCapacityIfPresentOrThrow());
			assertNull(product.getDimension());
			assertEquals(Optional.empty(), product.getDimensionIfPresentOrThrow());
			assertNull(product.getWarrantyOrThrow());
			assertEquals(Optional.empty(), product.getWarrantyIfPresentOrThrow());
			assertEquals(List.of(), product.getManualsAsList());
		}

		/**
		 * A primitive boolean can represent a missing value as false.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Returns false for a primitive boolean with no value")
		@UseDataSet(DATA_SET)
		void shouldReturnFalseWhenBooleanAssociatedDataIsMissing(@Nonnull EvitaSessionContract session) {
			assertAll(
				() -> assertFalse(fetch(session, AssociatedDataContract.class, FILLED_PRODUCT).isFragile()),
				() -> assertFalse(
					fetch(session, AssociatedDataContract.class, BLANK_PRODUCT, associatedDataContentAll()).isFragile()
				),
				() -> assertTrue(
					fetch(session, AssociatedDataContract.class, FILLED_PRODUCT, associatedDataContentAll()).isFragile()
				),
				() -> assertFalse(fetch(session, FragilityRecord.class, FILLED_PRODUCT).fragile()),
				() -> assertFalse(
					fetch(session, FragilityRecord.class, BLANK_PRODUCT, associatedDataContentAll()).fragile()
				)
			);
		}

	}

	@Nested
	@DisplayName("Value not fetched")
	class NotFetchedValueTest {

		/**
		 * The stored value must not be mistaken for a missing one when the method can say the difference.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should throw when the associated data were not fetched and the method declares the exception")
		@UseDataSet(DATA_SET)
		void shouldThrowWhenAssociatedDataWereNotFetchedAndExceptionIsDeclared(
			@Nonnull EvitaSessionContract session
		) {
			final AssociatedDataContract product = fetch(session, AssociatedDataContract.class, FILLED_PRODUCT);

			assertThrows(ContextMissingException.class, product::getNotesAsListOrThrow);
			assertAll(
				() -> assertThrows(ContextMissingException.class, product::getNotesAsSetOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getCapacityIfPresentOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getNotesIfPresentOrThrow),
				() -> assertThrows(ContextMissingException.class, product::isFragileOrThrow)
			);
			assertThrows(ContextMissingException.class, product::getWarrantyOrThrow);
			assertThrows(ContextMissingException.class, () -> product.getWarrantyOrThrow(Locale.ENGLISH));
		}

		/**
		 * A method that declares no exception must not surprise the caller with one, nor with a null wrapper.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when the method declares no exception")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenAssociatedDataWereNotFetchedAndNoExceptionIsDeclared(
			@Nonnull EvitaSessionContract session
		) {
			final AssociatedDataContract product = fetch(session, AssociatedDataContract.class, FILLED_PRODUCT);

			assertNull(product.getNotes());
			assertEquals(Optional.empty(), product.getNotesAsArrayIfPresent());
			assertEquals(OptionalInt.empty(), product.getCapacityIfPresent());
			assertEquals(OptionalLong.empty(), product.getVolumeIfPresent());
			assertNull(product.getDimension());
			assertEquals(Optional.empty(), product.getDimensionIfPresent());
			assertNull(product.getWarranty());
			assertEquals(Optional.empty(), product.getPackagingIfPresent());
			assertAll(
				() -> assertEquals(List.of(), product.getNotesAsCollection()),
				() -> assertEquals(Set.of(), product.getNotesAsSet()),
				() -> assertEquals(List.of(), product.getManualsAsList())
			);
		}

	}

	@Nested
	@DisplayName("Localized value")
	class LocalizedValueTest {

		/**
		 * The only fetched locale is the one to read when the method has no argument.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the value of the only fetched locale when no locale is passed")
		@UseDataSet(DATA_SET)
		void shouldReturnValueOfOnlyFetchedLocaleWhenNoLocaleIsPassed(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.GERMAN)
			);

			assertEquals("2 Jahre", product.getWarranty());
			assertArrayEquals(new String[]{"Aufbau", "Pflege"}, product.getManuals());
			assertEquals(List.of("Aufbau", "Pflege"), product.getManualsAsList());
			assertEquals(Set.of("Aufbau", "Pflege"), product.getManualsAsSet());
			assertEquals(Optional.of(new Dimension("Karton", 2)), product.getPackagingIfPresent());
		}

		/**
		 * With several fetched locales the argument chooses the translation in every return type.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the translation in the passed locale when several locales were fetched")
		@UseDataSet(DATA_SET)
		void shouldReturnTranslationInPassedLocaleWhenSeveralLocalesWereFetched(
			@Nonnull EvitaSessionContract session
		) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.ENGLISH, Locale.GERMAN)
			);

			assertEquals("2 years", product.getWarranty(Locale.ENGLISH));
			assertEquals("2 Jahre", product.getWarranty(Locale.GERMAN));
			assertArrayEquals(new String[]{"assembly", "care"}, product.getManuals(Locale.ENGLISH));
			assertEquals(List.of("Aufbau", "Pflege"), product.getManualsAsList(Locale.GERMAN));
			assertEquals(Set.of("Aufbau", "Pflege"), product.getManualsAsSet(Locale.GERMAN));
			assertEquals(Optional.of(Set.of("Aufbau", "Pflege")), product.getManualsAsSetIfPresent(Locale.GERMAN));
			assertEquals(new Dimension("Karton", 2), product.getPackaging(Locale.GERMAN));
		}

		/**
		 * A translation that exists but was not fetched is the case that silently hides data when it is mixed up.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell a translation that was not fetched when the passed locale was not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenPassedLocaleWasNotFetched(@Nonnull EvitaSessionContract session) {
			final AssociatedDataContract product = fetch(
				session, AssociatedDataContract.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.ENGLISH)
			);

			assertThrows(ContextMissingException.class, () -> product.getWarrantyOrThrow(Locale.GERMAN));
			assertNull(product.getWarranty(Locale.GERMAN));
			assertNull(product.getPackaging(Locale.GERMAN));
			assertEquals(Optional.empty(), product.getManualsAsSetIfPresent(Locale.GERMAN));
		}

	}

	@Nested
	@DisplayName("Value passed to a record")
	class RecordTest {

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should reject a scalar record field for array data")
		@UseDataSet(DATA_SET)
		void shouldRejectScalarArrayTarget(@Nonnull EvitaSessionContract session) {
			assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, InvalidNotesRecord.class, FILLED_PRODUCT, associatedDataContentAll()
			));
		}

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should reject concatenating manual lists from multiple locales")
		@UseDataSet(DATA_SET)
		void shouldRejectAmbiguousLists(@Nonnull EvitaSessionContract session) {
			final EntityClassInvalidException error = assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, ManualsRecord.class, FILLED_PRODUCT, associatedDataContentAll(), dataInLocalesAll()
			));
			assertInstanceOf(EvitaInvalidUsageException.class, error.getCause());
		}

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should convert only the selected translation to an enum")
		@UseDataSet(DATA_SET)
		void shouldReadLocalizedEnum(@Nonnull EvitaSessionContract session) {
			assertEquals(Status.AVAILABLE, fetch(
				session, ConditionRecord.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.GERMAN)
			).condition());
			assertNull(fetch(
				session, ConditionRecord.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.ENGLISH)
			).condition());
			assertNull(fetch(session, ConditionRecord.class, FILLED_PRODUCT).condition());
		}

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should reject ambiguous locales for a scalar enum")
		@UseDataSet(DATA_SET)
		void shouldRejectAmbiguousEnum(@Nonnull EvitaSessionContract session) {
			final EntityClassInvalidException error = assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, ConditionRecord.class, FILLED_PRODUCT, associatedDataContentAll(), dataInLocalesAll()
			));
			assertInstanceOf(EvitaInvalidUsageException.class, error.getCause());
		}

		/**
		 * A record reads the same translation as an interface method without an argument.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should fill a record with the values of the only fetched locale")
		@UseDataSet(DATA_SET)
		void shouldFillRecordWithValuesOfOnlyFetchedLocale(@Nonnull EvitaSessionContract session) {
			final AssociatedDataRecord product = fetch(
				session, AssociatedDataRecord.class, FILLED_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.GERMAN)
			);

			assertArrayEquals(new String[]{"fragile", "heavy"}, product.notes());
			assertEquals(Set.of("fragile", "heavy"), product.notesAsSet());
			assertEquals(List.of("fragile", "heavy"), List.copyOf(product.notesAsCollection()));
			assertEquals("2 Jahre", product.warranty());
			assertArrayEquals(new String[]{"Aufbau", "Pflege"}, product.manuals());
			assertEquals(List.of("Aufbau", "Pflege"), product.manualsAsList());
			assertEquals(Set.of("Aufbau", "Pflege"), product.manualsAsSet());
			assertEquals(new Dimension("Karton", 2), product.packaging());
		}

		/**
		 * A record has no other way to say "not set" or "not fetched" than null or an empty collection.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should create a record with nulls and empty collections when there is nothing to read")
		@UseDataSet(DATA_SET)
		void shouldCreateRecordWhenAssociatedDataAreNotSetOrNotFetched(@Nonnull EvitaSessionContract session) {
			final AssociatedDataRecord notSet = fetch(
				session, AssociatedDataRecord.class, BLANK_PRODUCT,
				associatedDataContentAll(), dataInLocales(Locale.ENGLISH)
			);
			final AssociatedDataRecord notFetched = fetch(session, AssociatedDataRecord.class, FILLED_PRODUCT);

			for (final AssociatedDataRecord product : List.of(notSet, notFetched)) {
				assertNull(product.notes());
				assertEquals(Set.of(), product.notesAsSet());
				assertEquals(List.of(), List.copyOf(product.notesAsCollection()));
				assertNull(product.warranty());
				assertNull(product.manuals());
				assertEquals(List.of(), product.manualsAsList());
				assertEquals(Set.of(), product.manualsAsSet());
				assertNull(product.packaging());
			}
		}

		/**
		 * An array component over a single localized value collects the translations, the same way it does for
		 * a localized attribute.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should collect one value per locale into an array when all locales were fetched")
		@UseDataSet(DATA_SET)
		void shouldCollectOneValuePerLocaleIntoArrayWhenAllLocalesWereFetched(@Nonnull EvitaSessionContract session) {
			final AllWarrantiesRecord product = fetch(
				session, AllWarrantiesRecord.class, FILLED_PRODUCT, associatedDataContentAll(), dataInLocalesAll()
			);

			assertEquals(2, product.warranties().length);
			assertEquals(Set.of("2 years", "2 Jahre"), Set.of(product.warranties()));
		}

	}

	/**
	 * Custom type stored as a complex data object.
	 *
	 * @param name name of the dimension
	 * @param size size of the dimension
	 */
	public record Dimension(
		@Nonnull String name,
		@Nonnull Integer size
	) implements Serializable {
	}

	/** Availability stored in the associated data by name. */
	public enum Status {
		AVAILABLE
	}

	/**
	 * Read contract with one method per documented return type.
	 */
	@EntityRef(Entities.PRODUCT)
	public interface AssociatedDataContract extends Serializable {
		/** @return the availability status */
		@AssociatedDataRef("status")
		@Nullable Status getStatus();

		/** @return the availability status, if available */
		@AssociatedDataRef("status")
		@Nonnull Optional<Status> getStatusIfPresent();

		/** @return the capacity as a long */
		@AssociatedDataRef(CAPACITY)
		@Nullable Long getCapacityAsLong();

		/** @return the capacity as an optional long */
		@AssociatedDataRef(CAPACITY)
		@Nonnull OptionalLong getCapacityAsOptionalLong();

		/** @return whether the product is fragile */
		@AssociatedDataRef("fragile")
		boolean isFragile();

		/**
		 * @return whether the product is fragile
		 * @throws ContextMissingException when the associated data were not fetched
		 */
		@AssociatedDataRef("fragile")
		boolean isFragileOrThrow() throws ContextMissingException;

		/** @return the notes as a set */
		@AssociatedDataRef(NOTES)
		@Nonnull Set<String> getNotesAsSet();


		/**
		 * Reads the capacity.
		 *
		 * @return the capacity, or an empty optional when there is none
		 */
		@AssociatedDataRef(CAPACITY)
		@Nonnull
		OptionalInt getCapacityIfPresent();

		/**
		 * Reads the capacity.
		 *
		 * @return the capacity, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(CAPACITY)
		@Nonnull
		OptionalInt getCapacityIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the volume.
		 *
		 * @return the volume, or an empty optional when there is none
		 */
		@AssociatedDataRef(VOLUME)
		@Nonnull
		OptionalLong getVolumeIfPresent();

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or null when there is none
		 */
		@AssociatedDataRef(NOTES)
		@Nullable
		String[] getNotes();

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or an empty collection when there is none
		 */
		@AssociatedDataRef(NOTES)
		@Nonnull
		Collection<String> getNotesAsCollection();

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or an empty list when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(NOTES)
		@Nonnull
		List<String> getNotesAsListOrThrow() throws ContextMissingException;

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or an empty set when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(NOTES)
		@Nonnull
		Set<String> getNotesAsSetOrThrow() throws ContextMissingException;

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or an empty optional when there is none
		 */
		@AssociatedDataRef(NOTES)
		@Nonnull
		Optional<String[]> getNotesAsArrayIfPresent();

		/**
		 * Reads the notes.
		 *
		 * @return the notes, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(NOTES)
		@Nonnull
		Optional<Collection<String>> getNotesIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the dimension.
		 *
		 * @return the dimension, or null when there is none
		 */
		@AssociatedDataRef(DIMENSION)
		@Nullable
		Dimension getDimension();

		/**
		 * Reads the dimension.
		 *
		 * @return the dimension, or an empty optional when there is none
		 */
		@AssociatedDataRef(DIMENSION)
		@Nonnull
		Optional<Dimension> getDimensionIfPresent();

		/**
		 * Reads the dimension.
		 *
		 * @return the dimension, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(DIMENSION)
		@Nonnull
		Optional<Dimension> getDimensionIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the warranty.
		 *
		 * @return the warranty, or null when there is none
		 */
		@AssociatedDataRef(WARRANTY)
		@Nullable
		String getWarranty();

		/**
		 * Reads the warranty.
		 *
		 * @return the warranty, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(WARRANTY)
		@Nullable
		String getWarrantyOrThrow() throws ContextMissingException;

		/**
		 * Reads the warranty.
		 *
		 * @return the warranty, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(WARRANTY)
		@Nonnull
		Optional<String> getWarrantyIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the warranty.
		 *
		 * @param locale the locale of the translation
		 * @return the warranty, or null when there is none
		 */
		@AssociatedDataRef(WARRANTY)
		@Nullable
		String getWarranty(@Nonnull Locale locale);

		/**
		 * Reads the warranty.
		 *
		 * @param locale the locale of the translation
		 * @return the warranty, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AssociatedDataRef(WARRANTY)
		@Nullable
		String getWarrantyOrThrow(@Nonnull Locale locale) throws ContextMissingException;

		/**
		 * Reads the manuals.
		 *
		 * @return the manuals, or null when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nullable
		String[] getManuals();

		/**
		 * Reads the manuals.
		 *
		 * @param locale the locale of the translation
		 * @return the manuals, or null when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nullable
		String[] getManuals(@Nonnull Locale locale);

		/**
		 * Reads the manuals.
		 *
		 * @return the manuals, or an empty list when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nonnull
		List<String> getManualsAsList();

		/**
		 * Reads the manuals.
		 *
		 * @param locale the locale of the translation
		 * @return the manuals, or an empty list when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nonnull
		List<String> getManualsAsList(@Nonnull Locale locale);

		/**
		 * Reads the manuals.
		 *
		 * @return the manuals, or an empty set when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nonnull
		Set<String> getManualsAsSet();

		/**
		 * Reads the manuals.
		 *
		 * @param locale the locale of the translation
		 * @return the manuals, or an empty set when there is none
		 */
		@AssociatedDataRef(MANUALS)
		@Nonnull
		Set<String> getManualsAsSet(@Nonnull Locale locale);

		/**
		 * @param locale requested translation
		 * @return the distinct values if this translation is available
		 */
		@AssociatedDataRef(MANUALS)
		@Nonnull Optional<Set<String>> getManualsAsSetIfPresent(@Nonnull Locale locale);

		/**
		 * Reads the packaging.
		 *
		 * @param locale the locale of the translation
		 * @return the packaging, or null when there is none
		 */
		@AssociatedDataRef(PACKAGING)
		@Nullable
		Dimension getPackaging(@Nonnull Locale locale);

		/**
		 * Reads the packaging.
		 *
		 * @return the packaging, or an empty optional when there is none
		 */
		@AssociatedDataRef(PACKAGING)
		@Nonnull
		Optional<Dimension> getPackagingIfPresent();

	}

	/**
	 * Immutable read contract filled through the constructor.
	 *
	 * @param id                the primary key of the product
	 * @param notes              notes in stored order
	 * @param notesAsSet         distinct notes
	 * @param notesAsCollection array associated data as a collection
	 * @param warranty          localized string
	 * @param manuals           localized array associated data as an array
	 * @param manualsAsList     localized array associated data as a list
	 * @param manualsAsSet      localized array associated data as a set
	 * @param packaging         localized complex object
	 * @param status            availability status
	 */
	@EntityRef(Entities.PRODUCT)
	public record AssociatedDataRecord(
		@PrimaryKeyRef int id,
		@AssociatedDataRef(NOTES) @Nullable String[] notes,
		@AssociatedDataRef(NOTES) @Nonnull Set<String> notesAsSet,
		@AssociatedDataRef(NOTES) @Nonnull Collection<String> notesAsCollection,
		@AssociatedDataRef(WARRANTY) @Nullable String warranty,
		@AssociatedDataRef(MANUALS) @Nullable String[] manuals,
		@AssociatedDataRef(MANUALS) @Nonnull List<String> manualsAsList,
		@AssociatedDataRef(MANUALS) @Nonnull Set<String> manualsAsSet,
		@AssociatedDataRef(PACKAGING) @Nullable Dimension packaging,
		@AssociatedDataRef("status") @Nullable Status status
	) implements Serializable {
	}

	/**
	 * Projects associated data as a primitive boolean.
	 *
	 * @param fragile whether the product is fragile
	 */
	@EntityRef(Entities.PRODUCT)
	public record FragilityRecord(@AssociatedDataRef("fragile") boolean fragile) implements Serializable {
	}

	/**
	 * Projection with an array component over a single localized value.
	 *
	 * @param id         the primary key of the product
	 * @param warranties one value per fetched locale
	 */
	@EntityRef(Entities.PRODUCT)
	public record AllWarrantiesRecord(
		@PrimaryKeyRef int id,
		@AssociatedDataRef(WARRANTY) @Nonnull String[] warranties
	) implements Serializable {
	}

	/** @param condition localized status stored as a string */
	@EntityRef(Entities.PRODUCT)
	public record ConditionRecord(@AssociatedDataRef("condition") @Nullable Status condition) implements Serializable {
	}

	/** @param notes invalid scalar target for an array */
	@EntityRef(Entities.PRODUCT)
	public record InvalidNotesRecord(@AssociatedDataRef(NOTES) @Nullable String notes) implements Serializable {
	}

	/** @param manuals translated manuals in storage order */
	@EntityRef(Entities.PRODUCT)
	public record ManualsRecord(@Nonnull List<String> manuals) implements Serializable {
	}
}
