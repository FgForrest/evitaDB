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

package io.evitadb.spike;

import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import com.esotericsoftware.kryo.util.Util;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.builder.InternalEntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.MutationEntitySchemaAccessor;
import io.evitadb.store.kryo.VersionedKryo;
import io.evitadb.store.schema.SchemaKryoConfigurer;
import io.evitadb.store.shared.kryo.SharedClassesConfigurer;
import io.evitadb.store.shared.kryo.VersionedKryoFactory;
import io.evitadb.utils.NamingConvention;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import javax.annotation.Nonnull;
import java.util.EnumSet;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Measures versioned Kryo factory creation and steady-state serialization of a schema with localized and indexed
 * attributes, associated data and a reference. Storage uses the schema configurer and its custom serializers.
 * Run with `-prof gc` to capture allocation per operation. Set
 * `-Devitadb.benchmark.expectedKryoUnsafe=true` or `false` in the JMH fork to verify its Kryo backend.
 * Run each factory version in a separate fork because Kryo caches its Unsafe selection at class initialization.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(2)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@State(Scope.Thread)
public class KryoVersionedFactoryBenchmark {
	private VersionedKryo kryo;
	private EntitySchema schema;
	private Output output;
	private Input input;

	/** Creates the first Kryo instance in this fork and validates the benchmark data before measurement. */
	@Setup
	public void setUp() {
		this.kryo = createFactoryInstance();
		final String expectedUnsafe = System.getProperty("evitadb.benchmark.expectedKryoUnsafe");
		if (expectedUnsafe != null && !expectedUnsafe.equals(Boolean.toString(Util.unsafe))) {
			throw new IllegalStateException(
				"Expected Kryo Unsafe to be " + expectedUnsafe + ", but was " + Util.unsafe
			);
		}
		this.schema = createSchema();
		this.output = new Output(16_384);
		this.kryo.writeObject(this.output, this.schema);
		this.input = new Input(this.output.toBytes());
		final EntitySchema decoded = readSchema();
		if (!this.schema.equals(decoded) || this.input.position() != this.output.position()) {
			throw new IllegalStateException("The benchmark schema did not round-trip.");
		}
	}

	/**
	 * Creates and registers serializers on a fresh versioned Kryo instance after class initialization.
	 *
	 * @return the configured instance
	 */
	@Nonnull
	@Benchmark
	public VersionedKryo createFactoryInstance() {
		return VersionedKryoFactory.createKryo(
			1L, SchemaKryoConfigurer.INSTANCE.andThen(SharedClassesConfigurer.INSTANCE)
		);
	}

	/**
	 * Writes the schema into a reusable buffer so the measurement captures the serializer allocations.
	 *
	 * @return serialized byte count
	 */
	@Benchmark
	public int writeSchema() {
		this.output.reset();
		this.kryo.writeObject(this.output, this.schema);
		return this.output.position();
	}

	/**
	 * Reads the prepared schema bytes through the registered serializers.
	 *
	 * @return the deserialized schema
	 */
	@Nonnull
	@Benchmark
	public EntitySchema readSchema() {
		this.input.reset();
		return this.kryo.readObject(this.input, EntitySchema.class);
	}

	/**
	 * Defines the schema used for the read and write measurements.
	 *
	 * @return an immutable schema containing a mix of indexed and localized fields
	 */
	@Nonnull
	private static EntitySchema createSchema() {
		final String catalogName = "benchmark";
		final CatalogSchema catalog = CatalogSchema._internalBuild(
			catalogName,
			NamingConvention.generate(catalogName),
			null,
			EnumSet.allOf(CatalogEvolutionMode.class),
			MutationEntitySchemaAccessor.INSTANCE
		);
		final EntitySchemaBuilder builder = new InternalEntitySchemaBuilder(
			catalog, EntitySchema._internalBuild("Product")
		)
			.withPrice()
			.withLocale(Locale.ENGLISH, Locale.forLanguageTag("cs-CZ"))
			.withAssociatedData("description", String.class, field -> field.localized())
			.withReferenceToEntity("category", "Category", Cardinality.ZERO_OR_MORE, ref -> ref.indexedForFiltering());
		for (int index = 0; index < 16; index++) {
			builder.withAttribute("name" + index, String.class, field -> field.localized().filterable());
			builder.withAttribute("rank" + index, Long.class, field -> field.sortable());
		}
		return (EntitySchema) builder.toInstance();
	}
}
