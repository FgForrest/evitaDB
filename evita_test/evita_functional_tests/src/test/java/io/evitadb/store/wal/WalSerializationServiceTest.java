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

package io.evitadb.store.wal;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.CreateAssociatedDataSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaConflictResolutionOverrideMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.SetAssociatedDataSchemaSearchableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaConflictResolutionOverrideMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaAcceleratedMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaSearchableMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.SetAttributeSchemaNormalizedMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaConflictResolutionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaConflictResolutionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.SetReferenceSchemaConflictResolutionOverrideMutation;
import io.evitadb.api.query.expression.ExpressionFactory;
import io.evitadb.dataType.ComplexDataObject;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.expression.Expression;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.test.Entities;
import io.evitadb.test.TestConstants;
import io.evitadb.test.generator.DataGenerator;
import io.evitadb.utils.NamingConvention;
import lombok.Data;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.SERIALIZATION;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;

/**
 * Test verifies behavior of {@link WalKryoConfigurer} and subsequent serialization.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@Tag(STORAGE)
@Tag(WAL)
class WalSerializationServiceTest {

	@Nonnull
	@SuppressWarnings("Convert2MethodRef")
	private static EntitySchemaBuilder constructSomeSchema(@Nonnull InternalEntitySchemaBuilder schemaBuilder) {
		return schemaBuilder
			/* all is strictly verified but associated data and facets can be added on the fly */
			.verifySchemaButAllow(EvolutionMode.ADDING_ASSOCIATED_DATA, EvolutionMode.ADDING_REFERENCES)
			/* product are not organized in the tree */
			.withHierarchy()
			/* prices are referencing another entity stored in Evita */
			.withPriceInCurrency(
				Currency.getInstance("GBP"),
				Currency.getInstance("EUR"),
				Currency.getInstance("USD"),
				Currency.getInstance("CZK")
			)
			/* en + cs localized attributes and associated data are allowed only */
			.withLocale(Locale.ENGLISH, new Locale("cs", "CZ"))
			/* here we define list of attributes with indexes for search / sort */
			.withAttribute("code", String.class, whichIs -> whichIs.unique())
			.withAttribute("url", String.class, whichIs -> whichIs.unique().localized())
			.withAttribute("oldEntityUrls", String[].class, whichIs -> whichIs.filterable().localized())
			.withAttribute("name", String.class, whichIs -> whichIs.filterable().sortable())
			.withAttribute("ean", String.class, whichIs -> whichIs.filterable())
			.withAttribute("priority", Long.class, whichIs -> whichIs.sortable())
			.withAttribute("validity", DateTimeRange.class, whichIs -> whichIs.filterable())
			.withAttribute("quantity", BigDecimal.class, whichIs -> whichIs.filterable().indexDecimalPlaces(2))
			.withAttribute("alias", Boolean.class, whichIs -> whichIs.filterable())
			/* here we define set of associated data, that can be stored along with entity */
			.withAssociatedData("referencedFiles", ReferencedFileSet.class)
			.withAssociatedData("labels", Labels.class, whichIs -> whichIs.localized())
			/* here we define facets that relate to another entities stored in Evita */
			.withReferenceToEntity(
				Entities.CATEGORY,
				Entities.CATEGORY,
				Cardinality.ZERO_OR_MORE,
				whichIs ->
					/* we can specify special attributes on relation */
					whichIs.indexedForFilteringAndPartitioning().withAttribute("categoryPriority", Long.class, thatIs -> thatIs.sortable())
			)
			/* for indexed facets we can compute "counts" */
			.withReferenceToEntity(
				Entities.BRAND,
				Entities.BRAND,
				Cardinality.ZERO_OR_ONE,
				whichIs -> whichIs.faceted()
			)
			/* facets may be also represented be entities unknown to Evita */
			.withReferenceTo(
				"stock",
				"stock",
				Cardinality.ZERO_OR_MORE,
				whichIs -> whichIs.faceted()
			)
			/* we can create reflected references to other entities */
			.withReflectedReferenceToEntity(
				"referencedInCategories",
				Entities.CATEGORY,
				"productsInCategory",
				whichIs -> {
					whichIs.withAttributesInheritedExcept("categoryPriority");
				}
			);
	}

	@Test
	void shouldSerializeAndDeserializeSchemaMutations() {
		final EntitySchema productSchema = EntitySchema._internalBuild(Entities.PRODUCT);
		final ByteArrayOutputStream baos = new ByteArrayOutputStream(2048);
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final ModifyEntitySchemaMutation mutation = constructSomeSchema(
			new InternalEntitySchemaBuilder(
				CatalogSchema._internalBuild(TestConstants.TEST_CATALOG, NamingConvention.generate(TestConstants.TEST_CATALOG), null, EnumSet.allOf(CatalogEvolutionMode.class), EmptyEntitySchemaAccessor.INSTANCE),
				productSchema
			)
		)
			.toMutation()
			.orElseThrow();

		try (final Output output = new Output(baos)) {
			walKryo.writeClassAndObject(output, mutation);
		}

		final byte[] serializedWal = baos.toByteArray();
		assertNotNull(serializedWal);
		assertTrue(serializedWal.length > 0);

		final ModifyEntitySchemaMutation deserializedMutation;
		try (final Input input = new Input(new ByteArrayInputStream(serializedWal))) {
			deserializedMutation = (ModifyEntitySchemaMutation) walKryo.readClassAndObject(input);
		}
		assertEquals(mutation, deserializedMutation);
	}

	@Test
	void shouldRoundTripConflictResolutionOverrideOnCreateSchemaMutations() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);

		// each Create*SchemaMutation carries a NON-default override — a plain compile pass cannot catch the field
		// being silently dropped/defaulted on the WAL replay path, only an explicit round-trip assertion can
		final CreateAttributeSchemaMutation attributeMutation = new CreateAttributeSchemaMutation(
			"code", null, null, null, null, null, null, null,
			false, false, false, String.class, null, 0,
			ConflictResolutionOverride.GRANULAR
		);
		final CreateGlobalAttributeSchemaMutation globalAttributeMutation = new CreateGlobalAttributeSchemaMutation(
			"url", null, null, null, null, null, null, null, null,
			false, false, false, String.class, null, 0,
			ConflictResolutionOverride.GRANULAR
		);
		final CreateAssociatedDataSchemaMutation associatedDataMutation = new CreateAssociatedDataSchemaMutation(
			"labels", null, null, String.class, false, false,
			ConflictResolutionOverride.ENTITY
		);
		final CreateReferenceSchemaMutation referenceMutation = new CreateReferenceSchemaMutation(
			"brand", null, null, Cardinality.ZERO_OR_ONE, "brand", true, null, false,
			null, null, null, null, null, null,
			ConflictResolutionOverride.ENTITY
		);

		assertEquals(
			ConflictResolutionOverride.GRANULAR,
			roundTrip(walKryo, attributeMutation).getConflictResolutionOverride()
		);
		assertEquals(
			ConflictResolutionOverride.GRANULAR,
			roundTrip(walKryo, globalAttributeMutation).getConflictResolutionOverride()
		);
		assertEquals(
			ConflictResolutionOverride.ENTITY,
			roundTrip(walKryo, associatedDataMutation).getConflictResolutionOverride()
		);
		assertEquals(
			ConflictResolutionOverride.ENTITY,
			roundTrip(walKryo, referenceMutation).getConflictResolutionOverride()
		);
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should round-trip filter accelerators on all three mutations that carry them")
	void shouldRoundTripAcceleratorsOnAttributeMutations() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final ScopedAttributeFilterAccelerators[] substringInLive = {
			new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
		};

		// the same acceleration expressed through each of the three mutation shapes that transport it - a WAL entry
		// whose accelerators were dropped on the way out would replay as a plainly filterable attribute, and nothing
		// downstream would report a problem
		final SetAttributeSchemaAcceleratedMutation setAcceleratedMutation =
			new SetAttributeSchemaAcceleratedMutation(
				"name", new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
			);
		final CreateAttributeSchemaMutation attributeMutation = new CreateAttributeSchemaMutation(
			"code", null, null, null,
			Scope.DEFAULT_SCOPES, substringInLive, null, Scope.NO_SCOPE,
			false, false, false, String.class, null, 0,
			ConflictResolutionOverride.INHERITED
		);
		final CreateGlobalAttributeSchemaMutation globalAttributeMutation = new CreateGlobalAttributeSchemaMutation(
			"url", null, null, null, null,
			Scope.DEFAULT_SCOPES, substringInLive, null, Scope.NO_SCOPE,
			false, false, false, String.class, null, 0,
			ConflictResolutionOverride.INHERITED
		);

		assertArrayEquals(
			substringInLive, roundTrip(walKryo, setAcceleratedMutation).getAcceleratorsInScopes()
		);
		assertArrayEquals(
			substringInLive, roundTrip(walKryo, attributeMutation).getAcceleratorsInScopes()
		);
		assertArrayEquals(
			substringInLive, roundTrip(walKryo, globalAttributeMutation).getAcceleratorsInScopes()
		);
	}

	/** Existing WAL ids must survive independently appended fulltext mutations. */
	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should preserve the normalization WAL id when adding searchable associated data")
	@Tag(FULLTEXT)
	void shouldPreserveNormalizationRegistrationId() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		assertEquals(519, walKryo.getRegistration(SetAttributeSchemaNormalizedMutation.class).getId());
		assertEquals(520, walKryo.getRegistration(SetAssociatedDataSchemaSearchableMutation.class).getId());
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should round-trip the searchable scopes on all three mutations that carry them")
	@Tag(FULLTEXT)
	void shouldRoundTripSearchableScopesOnAttributeMutations() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final Scope[] bothScopes = {Scope.LIVE, Scope.ARCHIVED};

		// a WAL entry whose searchable scopes were dropped on the way out would replay as an attribute nobody can
		// search by, and nothing downstream would report a problem - and the accelerators written just before them
		// must survive unshifted
		final ScopedAttributeFilterAccelerators[] substringInLive = {
			new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
		};
		final SetAttributeSchemaSearchableMutation setSearchableMutation =
			new SetAttributeSchemaSearchableMutation("name", bothScopes);
		final CreateAttributeSchemaMutation attributeMutation = new CreateAttributeSchemaMutation(
			"name", null, null, null,
			Scope.DEFAULT_SCOPES, substringInLive, bothScopes, Scope.NO_SCOPE,
			true, false, false, String.class, null, 0,
			ConflictResolutionOverride.INHERITED
		);
		final CreateGlobalAttributeSchemaMutation globalAttributeMutation = new CreateGlobalAttributeSchemaMutation(
			"title", null, null, null, null,
			Scope.DEFAULT_SCOPES, substringInLive, bothScopes, Scope.NO_SCOPE,
			true, false, false, String.class, null, 0,
			ConflictResolutionOverride.INHERITED
		);

		assertEquals(setSearchableMutation, roundTrip(walKryo, setSearchableMutation));
		final CreateAttributeSchemaMutation attributeRoundTrip = roundTrip(walKryo, attributeMutation);
		assertArrayEquals(bothScopes, attributeRoundTrip.getSearchableInScopes());
		assertArrayEquals(substringInLive, attributeRoundTrip.getAcceleratorsInScopes());
		assertEquals(attributeMutation, attributeRoundTrip);
		final CreateGlobalAttributeSchemaMutation globalRoundTrip = roundTrip(walKryo, globalAttributeMutation);
		assertArrayEquals(bothScopes, globalRoundTrip.getSearchableInScopes());
		assertArrayEquals(substringInLive, globalRoundTrip.getAcceleratorsInScopes());
		assertEquals(globalAttributeMutation, globalRoundTrip);
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should round-trip the searchable scopes and the text expression of associated data")
	@Tag(FULLTEXT)
	void shouldRoundTripSearchableAssociatedDataMutations() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final Scope[] bothScopes = {Scope.LIVE, Scope.ARCHIVED};
		final Expression textExpression = ExpressionFactory.parse("$value.blocks.*[$.text]");

		final SetAssociatedDataSchemaSearchableMutation setSearchable =
			new SetAssociatedDataSchemaSearchableMutation("article", bothScopes, textExpression);
		final SetAssociatedDataSchemaSearchableMutation setRoundTrip = roundTrip(walKryo, setSearchable);
		assertArrayEquals(bothScopes, setRoundTrip.getSearchableInScopes());
		assertEquals(textExpression, setRoundTrip.getTextExpression());
		assertEquals(setSearchable, setRoundTrip);

		final SetAssociatedDataSchemaSearchableMutation withdrawal =
			new SetAssociatedDataSchemaSearchableMutation("article", false);
		assertEquals(withdrawal, roundTrip(walKryo, withdrawal));

		final CreateAssociatedDataSchemaMutation create = new CreateAssociatedDataSchemaMutation(
			"article", "description", null, ComplexDataObject.class, true, false, bothScopes, textExpression,
			ConflictResolutionOverride.GRANULAR,
			null, null, null
		);
		final CreateAssociatedDataSchemaMutation createRoundTrip = roundTrip(walKryo, create);
		assertArrayEquals(bothScopes, createRoundTrip.getSearchableInScopes());
		assertEquals(textExpression, createRoundTrip.getTextExpression());
		assertEquals(ConflictResolutionOverride.GRANULAR, createRoundTrip.getConflictResolutionOverride());
		assertEquals(create, createRoundTrip);

		final CreateAssociatedDataSchemaMutation plainCreate = new CreateAssociatedDataSchemaMutation(
			"body", null, null, String.class, true, false
		);
		assertEquals(plainCreate, roundTrip(walKryo, plainCreate));
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should round-trip a mutation withdrawing searchability from every scope")
	@Tag(FULLTEXT)
	void shouldRoundTripSearchabilityWithdrawal() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final SetAttributeSchemaSearchableMutation withdrawal = new SetAttributeSchemaSearchableMutation("name", false);

		final SetAttributeSchemaSearchableMutation roundTripped = roundTrip(walKryo, withdrawal);
		assertArrayEquals(Scope.NO_SCOPE, roundTripped.getSearchableInScopes());
		assertFalse(roundTripped.isSearchable());
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should round-trip an accelerator declared on a unique-only attribute")
	void shouldRoundTripAcceleratorOnUniqueOnlyCreateMutation() {
		// the attribute is never made filterable - `unique()` alone supplies the filter index the accelerator rides
		// on. The create mutation validates that at construction time from its own payload, so this is what proves
		// the mutation-side rule agrees with the schema-side one, and that the pair survives a WAL round-trip
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final ScopedAttributeFilterAccelerators[] substringInLive = {
			new ScopedAttributeFilterAccelerators(Scope.LIVE, AttributeFilterAccelerator.SUBSTRING_SEARCH)
		};
		final ScopedAttributeUniquenessType[] uniqueInLive = {
			new ScopedAttributeUniquenessType(Scope.LIVE, AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION)
		};

		final CreateAttributeSchemaMutation uniqueOnly = new CreateAttributeSchemaMutation(
			"code", null, null, uniqueInLive,
			Scope.NO_SCOPE, substringInLive, null, Scope.NO_SCOPE,
			false, false, false, String.class, null, 0,
			ConflictResolutionOverride.INHERITED
		);

		final CreateAttributeSchemaMutation roundTripped = roundTrip(walKryo, uniqueOnly);
		assertArrayEquals(substringInLive, roundTripped.getAcceleratorsInScopes());
		assertArrayEquals(Scope.NO_SCOPE, roundTripped.getFilterableInScopes());
		assertArrayEquals(uniqueInLive, roundTripped.getUniqueInScopes());
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	@DisplayName("should write an empty accelerator array and an absent one as the very same bytes")
	void shouldWriteEmptyAndAbsentAcceleratorArraysIdentically() {
		// this equivalence is what lets a client that declares nothing and one that declares an explicitly empty axis
		// agree on the same record: the presence flag collapses both "no carriers" shapes into one, so they are the
		// same bytes and the same mutation
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final SetAttributeSchemaAcceleratedMutation fromEmptyArray = new SetAttributeSchemaAcceleratedMutation(
			"name", ScopedAttributeFilterAccelerators.EMPTY
		);
		final SetAttributeSchemaAcceleratedMutation fromAbsentField = new SetAttributeSchemaAcceleratedMutation(
			"name", (ScopedAttributeFilterAccelerators[]) null
		);

		assertArrayEquals(serialize(walKryo, fromEmptyArray), serialize(walKryo, fromAbsentField));
		assertEquals(fromEmptyArray, roundTrip(walKryo, fromEmptyArray));
		assertEquals(fromEmptyArray, roundTrip(walKryo, fromAbsentField));
	}

	@Test
	@Tag(SERIALIZATION)
	@Tag(SCHEMA)
	void shouldRoundTripDedicatedConflictResolutionMutations() {
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);

		// the five stand-alone mutations exist solely to carry a conflict resolution setting — the WAL replay path
		// must preserve it verbatim, so each mutation deliberately carries a NON-default value that a silent drop
		// would turn back into the inherited default
		final SetAttributeSchemaConflictResolutionOverrideMutation attributeMutation =
			new SetAttributeSchemaConflictResolutionOverrideMutation("code", ConflictResolutionOverride.GRANULAR);
		final SetAssociatedDataSchemaConflictResolutionOverrideMutation associatedDataMutation =
			new SetAssociatedDataSchemaConflictResolutionOverrideMutation("labels", ConflictResolutionOverride.ENTITY);
		final SetReferenceSchemaConflictResolutionOverrideMutation referenceMutation =
			new SetReferenceSchemaConflictResolutionOverrideMutation("brand", ConflictResolutionOverride.GRANULAR);

		// the Modify* mutations carry a whole ConflictResolution — a coarse ENTITY policy plus a non-empty granularity
		// set, exercising both axes of the value object across the wire
		final ConflictResolution catalogResolution = new ConflictResolution(
			ConflictPolicy.ENTITY,
			EnumSet.of(GranularConflictPolicy.ENTITY_ATTRIBUTE, GranularConflictPolicy.PRICE)
		);
		final ConflictResolution entityResolution = new ConflictResolution(
			ConflictPolicy.ENTITY,
			EnumSet.of(GranularConflictPolicy.REFERENCE)
		);
		final ModifyCatalogSchemaConflictResolutionMutation catalogMutation =
			new ModifyCatalogSchemaConflictResolutionMutation(catalogResolution);
		final ModifyEntitySchemaConflictResolutionMutation entityMutation =
			new ModifyEntitySchemaConflictResolutionMutation(entityResolution);

		assertEquals(
			ConflictResolutionOverride.GRANULAR,
			roundTrip(walKryo, attributeMutation).getConflictResolutionOverride()
		);
		assertEquals(
			ConflictResolutionOverride.ENTITY,
			roundTrip(walKryo, associatedDataMutation).getConflictResolutionOverride()
		);
		assertEquals(
			ConflictResolutionOverride.GRANULAR,
			roundTrip(walKryo, referenceMutation).getConflictResolutionOverride()
		);
		assertEquals(
			catalogResolution,
			roundTrip(walKryo, catalogMutation).getConflictResolution()
		);
		assertEquals(
			entityResolution,
			roundTrip(walKryo, entityMutation).getConflictResolution()
		);
	}

	/**
	 * Serializes the supplied mutation through the WAL kryo and reads it back, returning the deserialized instance.
	 *
	 * @param walKryo  the WAL-configured kryo instance
	 * @param mutation the mutation to round-trip
	 * @param <T>      the concrete mutation type
	 * @return the deserialized mutation
	 */
	@Nonnull
	@SuppressWarnings("unchecked")
	private static <T> T roundTrip(@Nonnull Kryo walKryo, @Nonnull T mutation) {
		final ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
		try (final Output output = new Output(baos)) {
			walKryo.writeClassAndObject(output, mutation);
		}
		try (final Input input = new Input(new ByteArrayInputStream(baos.toByteArray()))) {
			return (T) walKryo.readClassAndObject(input);
		}
	}

	/**
	 * Serializes a mutation through the WAL kryo and hands back the raw bytes, so that two mutations can be compared
	 * by what they actually put on the wire rather than by what they happen to read back as.
	 *
	 * @param walKryo  the WAL-configured kryo instance
	 * @param mutation the mutation to serialize
	 * @return the bytes the mutation was written as
	 */
	@Nonnull
	private static byte[] serialize(@Nonnull Kryo walKryo, @Nonnull Object mutation) {
		final ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
		try (final Output output = new Output(baos)) {
			walKryo.writeClassAndObject(output, mutation);
		}
		return baos.toByteArray();
	}

	@Test
	void shouldSerializeAndDeserializeDataMutations() {
		final ByteArrayOutputStream baos = new ByteArrayOutputStream(4084);
		final Kryo walKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);

		final EntitySchemaContract productSchema = constructSomeSchema(
			new InternalEntitySchemaBuilder(
				CatalogSchema._internalBuild(TestConstants.TEST_CATALOG, NamingConvention.generate(TestConstants.TEST_CATALOG), null, EnumSet.allOf(CatalogEvolutionMode.class), EmptyEntitySchemaAccessor.INSTANCE),
				EntitySchema._internalBuild(Entities.PRODUCT)
			)
		)
			.toInstance();

		final DataGenerator dataGenerator = new DataGenerator();
		final List<EntityMutation> mutations = dataGenerator.generateEntities(
				productSchema,
				(s, faker) -> null,
				42
			)
			.limit(5)
			.map(it -> it.toMutation().orElseThrow())
			.toList();

		try (final Output output = new Output(baos)) {
			for (final EntityMutation mutation : mutations) {
				walKryo.writeClassAndObject(output, mutation);
			}
		}

		final byte[] serializedWal = baos.toByteArray();
		assertNotNull(serializedWal);
		assertTrue(serializedWal.length > 0);

		final List<EntityMutation> deserializedMutations = new ArrayList<>(5);
		try (final Input input = new Input(new ByteArrayInputStream(serializedWal))) {
			for (int i = 0; i < 5; i++) {
				try {
					deserializedMutations.add(
						(EntityMutation) walKryo.readClassAndObject(input)
					);
				} catch (Exception ex) {
					fail("Failed to deserialized mutation no #" + i, ex);
				}
			}
		}

		for (int i = 0; i < mutations.size(); i++) {
			final EntityMutation mutation = mutations.get(i);
			final EntityMutation deserializedMutation = deserializedMutations.get(i);
			assertEquals(mutation, deserializedMutation, "Mutation at position " + i + " differs");
		}
	}

	@Data
	public static class ReferencedFileSet implements Serializable {
		@Serial private static final long serialVersionUID = -1355676966187183143L;
		private String someField = "someValue";

	}

	@Data
	public static class Labels implements Serializable {
		@Serial private static final long serialVersionUID = 1121150156843379388L;
		private String someField = "someValue";

	}

}
