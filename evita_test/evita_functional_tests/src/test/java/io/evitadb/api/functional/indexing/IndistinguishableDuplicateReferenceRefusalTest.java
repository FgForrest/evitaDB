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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaEditor.ReferenceSchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.trafficRecording.MutationContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingContent;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.grpc.requestResponse.data.EntityConverter;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.referenceContentAllWithAttributes;
import static io.evitadb.api.query.QueryConstraints.referenceContentWithAttributes;
import static io.evitadb.api.query.QueryConstraints.referenceHaving;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.scope;
import static io.evitadb.test.TestTags.INDEXING;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that every upsert leaves references to the same target distinguishable by their representative values.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Indistinguishable duplicate reference refusal")
@Tag(INDEXING)
@Tag(REFERENCE)
class IndistinguishableDuplicateReferenceRefusalTest implements EvitaTestSupport {
	private static final String SCOPES_WITH_FLAG =
		"io.evitadb.api.functional.indexing.IndistinguishableDuplicateReferenceRefusalTest#scopesWithFlag";
	private static final String OWNER_TYPE = "Owner";
	private static final String TARGET_TYPE = "Target";
	private static final String LINKS = "links";
	private static final String INCOMING_LINKS = "incomingLinks";
	private static final String RANK = "rank";
	private static final String BAND = "band";
	private static final String NOTE = "note";
	private static final int OWNER_PK = 1;
	private static final int TARGET_PK = 2;
	private static final int OTHER_TARGET_PK = 3;
	private static final int FIRST_RANK = 10;
	private static final int SECOND_RANK = 20;
	private static final int THIRD_RANK = 30;

	private TestPaths paths;
	private Evita evita;

	/**
	 * Starts evitaDB in fresh test folders and defines an empty catalog.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("IndistinguishableDuplicateReferenceRefusal");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Closes evitaDB and clears the test folders.
	 */
	@AfterEach
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Supplies every scope combined with both values of a test-specific flag.
	 *
	 * @return pairs of a scope and a flag
	 */
	@Nonnull
	private static Stream<Arguments> scopesWithFlag() {
		return Arrays.stream(Scope.values())
			.flatMap(scope -> Stream.of(Arguments.of(scope, false), Arguments.of(scope, true)));
	}

	/**
	 * Defines the duplicate-allowing reference and seeds the owner with two references to one target ranked 10
	 * and 20.
	 *
	 * @param scope the scope of the seeded entities
	 */
	private void seed(@Nonnull Scope scope) {
		defineIndexedRankLinks(Cardinality.ZERO_OR_MORE_WITH_DUPLICATES);
		seedEntities(scope);
		update(session -> {
			fetchOwner(session).openForWrite()
				.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK))
				.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK))
				.upsertVia(session);
		});
	}

	/**
	 * Defines a reference indexed for filtering in every scope with a filterable representative rank.
	 *
	 * @param cardinality the cardinality of the outgoing reference
	 */
	private void defineIndexedRankLinks(@Nonnull Cardinality cardinality) {
		defineLinks(
			cardinality, ref -> ref.indexedForFilteringInScope(Scope.values()).withAttribute(
				RANK, Integer.class, attr -> attr.filterableInScope(Scope.values()).representative()
			)
		);
	}

	/**
	 * Defines a duplicate-allowing reference whose representative rank is an array.
	 *
	 * @param indexed whether the reference and its rank are indexed for filtering in every scope
	 */
	private void defineArrayLinks(boolean indexed) {
		if (indexed) {
			defineLinks(
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.indexedForFilteringInScope(Scope.values()).withAttribute(
					RANK, Integer[].class, attr -> attr.filterableInScope(Scope.values()).representative()
				)
			);
		} else {
			defineLinks(
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(RANK, Integer[].class, attr -> attr.representative())
			);
		}
	}

	/**
	 * Defines the endpoint schemas with the requested attribute configuration.
	 *
	 * @param cardinality the cardinality of the outgoing reference
	 * @param configuration the configuration of the outgoing reference
	 */
	private void defineLinks(
		@Nonnull Cardinality cardinality, @Nonnull Consumer<ReferenceSchemaBuilder> configuration
	) {
		update(session -> {
			session.defineEntitySchema(TARGET_TYPE).withoutGeneratedPrimaryKey().updateVia(session);
			session.defineEntitySchema(OWNER_TYPE)
				.withoutGeneratedPrimaryKey()
				.withReferenceToEntity(LINKS, TARGET_TYPE, cardinality, configuration)
				.updateVia(session);
		});
	}

	/**
	 * Inserts both targets and the owner.
	 *
	 * @param scope the scope of all three entities
	 */
	private void seedEntities(@Nonnull Scope scope) {
		update(session -> {
			session.createNewEntity(TARGET_TYPE, TARGET_PK).setScope(scope).upsertVia(session);
			session.createNewEntity(TARGET_TYPE, OTHER_TARGET_PK).setScope(scope).upsertVia(session);
			session.createNewEntity(OWNER_TYPE, OWNER_PK).setScope(scope).upsertVia(session);
		});
	}

	/**
	 * Seeds one duplicate with no rank and one with an explicit rank.
	 *
	 * @param scope the scope of the seeded entities
	 */
	private void seedMissingRank(@Nonnull Scope scope) {
		defineLinks(
			Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
			ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.nullable().representative())
		);
		seedEntities(scope);
		update(session -> {
			fetchOwner(session).openForWrite()
				.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> {})
				.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK))
				.upsertVia(session);
		});
	}

	/**
	 * Adds the reflected schema on the target, inheriting the representative attributes.
	 */
	private void defineMirror() {
		update(session -> {
			session.getEntitySchemaOrThrowException(TARGET_TYPE).openForWrite()
				.withReflectedReferenceToEntity(
					INCOMING_LINKS, OWNER_TYPE, LINKS,
					ref -> ref.indexedForFilteringInScope(Scope.values()).withAttributesInherited()
				)
				.updateVia(session);
		});
	}

	/**
	 * Runs a write in its own session.
	 *
	 * @param write the write to run
	 */
	private void update(@Nonnull Consumer<EvitaSessionContract> write) {
		this.evita.updateCatalog(TEST_CATALOG, write);
	}

	/**
	 * Runs a read in its own session.
	 *
	 * @param read the read to run
	 * @param <T> the type of the result
	 * @return the result of the read
	 */
	private <T> T read(@Nonnull Function<EvitaSessionContract, T> read) {
		return this.evita.queryCatalog(TEST_CATALOG, read);
	}

	/**
	 * Closes evitaDB and starts it again over the same test folders.
	 *
	 * @param recordTraffic whether the restarted instance records traffic and flushes closed sessions without delay
	 */
	private void restart(boolean recordTraffic) {
		final EvitaConfiguration.Builder builder = newTestEvitaConfigurationBuilder(this.paths);
		if (recordTraffic) {
			builder.server(
				ServerOptions.builder()
					.trafficRecording(
						TrafficRecordingOptions.builder()
							.enabled(true)
							.trafficFlushIntervalInMilliseconds(0L)
							.build()
					)
					.build()
			);
		}
		this.evita.close();
		this.evita = new Evita(builder.build());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Reads all ranks directly from the stored owner.
	 *
	 * @return the ranks in ascending order
	 */
	@Nonnull
	private List<Integer> ranks() {
		return read(session -> {
			return fetchOwner(session).getReferences(LINKS)
				.stream()
				.map(ref -> ref.<Integer>getAttribute(RANK))
				.sorted(Comparator.nullsFirst(Comparator.naturalOrder()))
				.toList();
		});
	}

	/**
	 * Reads the representative ranks from the target's stored mirrors.
	 *
	 * @return the ranks in ascending order
	 */
	@Nonnull
	private List<Integer> mirrorRanks() {
		return read(session -> {
			return fetchTarget(session)
				.getReferences(INCOMING_LINKS)
				.stream()
				.map(ref -> ref.<Integer>getAttribute(RANK))
				.sorted()
				.toList();
		});
	}

	/**
	 * Reads the stored keys of the references ranked 10 and 20.
	 *
	 * @return the key of the reference ranked 10 followed by the key of the one ranked 20
	 */
	@Nonnull
	private List<ReferenceKey> keysOfFirstAndSecondRank() {
		return read(session -> {
			return List.of(keyOfRank(session, FIRST_RANK), keyOfRank(session, SECOND_RANK));
		});
	}

	/**
	 * Asserts that a write is refused for a collision of the given tuple on the owner's reference.
	 *
	 * @param values the formatted representative tuple
	 * @param write the write that must be refused
	 */
	private void assertRefused(@Nonnull String values, @Nonnull Consumer<EvitaSessionContract> write) {
		assertCollision(assertThrows(InvalidMutationException.class, () -> update(write)), values);
	}

	/**
	 * Asserts that a refusal names the reference, its target and the colliding rank 20.
	 *
	 * @param exception the refusal thrown by the builder or engine
	 */
	private static void assertCollision(@Nonnull InvalidMutationException exception) {
		assertCollision(exception, "[" + SECOND_RANK + "]");
	}

	/**
	 * Asserts the reference, target and tuple reported by a refusal.
	 *
	 * @param exception the refusal thrown by the builder or engine
	 * @param values the formatted representative tuple
	 */
	private static void assertCollision(@Nonnull InvalidMutationException exception, @Nonnull String values) {
		final String message = exception.getMessage();
		assertTrue(message.contains("indistinguishable"), message);
		assertTrue(message.contains(LINKS), message);
		assertTrue(message.contains("target " + TARGET_PK), message);
		assertTrue(message.contains(values), message);
	}

	/**
	 * Asserts the tuple reported by the engine for a reflected reference, whose two ends are verified in an order
	 * that depends on which entity the upsert names.
	 *
	 * @param exception the refusal thrown by the engine
	 * @param values the formatted representative tuple
	 */
	private static void assertCollisionOnEitherEnd(
		@Nonnull InvalidMutationException exception, @Nonnull String values
	) {
		final String message = exception.getMessage();
		assertTrue(message.contains("indistinguishable duplicates with representative attributes " + values), message);
	}

	/**
	 * Sends raw local mutations of the owner in one upsert.
	 *
	 * @param session the write session
	 * @param mutations the mutations of the upsert
	 */
	private static void upsertOwner(@Nonnull EvitaSessionContract session, @Nonnull LocalMutation<?, ?>... mutations) {
		session.upsertEntity(new EntityUpsertMutation(OWNER_TYPE, OWNER_PK, EntityExistence.MUST_EXIST, mutations));
	}

	/**
	 * Sends a raw insert with its rank update in a single upsert.
	 *
	 * @param session the write session
	 * @param rank the rank of the new reference
	 */
	private static void insertReference(@Nonnull EvitaSessionContract session, int rank) {
		final ReferenceKey added = new ReferenceKey(LINKS, TARGET_PK, -1);
		upsertOwner(
			session,
			new InsertReferenceMutation(added),
			new ReferenceAttributeMutation(added, new UpsertAttributeMutation(RANK, rank))
		);
	}

	/**
	 * Changes the rank of one of the owner's references to the target through a raw attribute mutation.
	 *
	 * @param session the write session
	 * @param currentRank the rank of the edited reference
	 * @param newRank the rank to set
	 */
	private static void setRank(@Nonnull EvitaSessionContract session, int currentRank, int newRank) {
		upsertOwner(
			session,
			new ReferenceAttributeMutation(keyOfRank(session, currentRank), new UpsertAttributeMutation(RANK, newRank))
		);
	}

	/**
	 * Finds the key of the owner's reference to the target carrying the given rank.
	 *
	 * @param session the session to read with
	 * @param rank the rank of the reference
	 * @return the full reference key, including its internal primary key
	 */
	@Nonnull
	private static ReferenceKey keyOfRank(@Nonnull EvitaSessionContract session, int rank) {
		return fetchOwner(session).getReferences(LINKS, TARGET_PK)
			.stream()
			.filter(ref -> Integer.valueOf(rank).equals(ref.getAttribute(RANK)))
			.findFirst()
			.orElseThrow()
			.getReferenceKey();
	}

	/**
	 * Fetches the owner with all reference attributes.
	 *
	 * @param session the session to read with
	 * @return the owner entity
	 */
	@Nonnull
	private static SealedEntity fetchOwner(@Nonnull EvitaSessionContract session) {
		return session.getEntity(OWNER_TYPE, OWNER_PK, Scope.values(), referenceContentAllWithAttributes())
			.orElseThrow();
	}

	/**
	 * Fetches the target with all reference attributes.
	 *
	 * @param session the session to read with
	 * @return the target entity
	 */
	@Nonnull
	private static SealedEntity fetchTarget(@Nonnull EvitaSessionContract session) {
		return session.getEntity(TARGET_TYPE, TARGET_PK, Scope.values(), referenceContentAllWithAttributes())
			.orElseThrow();
	}

	/**
	 * Fetches the live owner with its references and only the listed reference attributes, the way a client would.
	 *
	 * @param session the session to read with
	 * @param overGrpc whether the entity passes through the gRPC conversion, which drops what was not fetched
	 * @param fetchedAttributes the reference attributes to fetch, none when empty
	 * @return the owner entity as the client sees it
	 */
	@Nonnull
	private static SealedEntity fetchOwnerForClient(
		@Nonnull EvitaSessionContract session, boolean overGrpc, @Nonnull String... fetchedAttributes
	) {
		final Query query = query(
			collection(OWNER_TYPE),
			filterBy(entityPrimaryKeyInSet(OWNER_PK)),
			require(entityFetch(
				fetchedAttributes.length == 0 ?
					referenceContent(LINKS) : referenceContentWithAttributes(LINKS, fetchedAttributes)
			))
		);
		final SealedEntity owner = session.queryOneSealedEntity(query).orElseThrow();
		if (!overGrpc) {
			return owner;
		}
		final SealedEntitySchema schema = session.getEntitySchemaOrThrowException(OWNER_TYPE);
		return EntityConverter.toEntity(
			wire -> schema,
			new EvitaRequest(query, OffsetDateTime.now(), SealedEntity.class, null),
			EntityConverter.toGrpcSealedEntity(owner, null),
			SealedEntity.class,
			EntityConverter.SEALED_ENTITY_TYPE_CONVERTER
		);
	}

	/**
	 * Reads the mutations recorded for a session: empty until they are flushed, `IndexNotReady` until indexed.
	 *
	 * @param sessionId the id of the recorded session
	 * @return the recorded mutations of the session
	 */
	@Nonnull
	private List<MutationContainer> readRecordedMutations(@Nonnull UUID sessionId) {
		return read(session -> {
			try (
				final Stream<TrafficRecording> recordings = ((EvitaInternalSessionContract) session).getRecordings(
					TrafficRecordingCaptureRequest.builder()
						.content(TrafficRecordingContent.BODY)
						.sessionId(sessionId)
						.type(TrafficRecordingType.MUTATION)
						.build()
				)
			) {
				return recordings.map(MutationContainer.class::cast).toList();
			}
		});
	}

	/**
	 * Exercises the reference creation entry points on both kinds of entity builder.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Builder inserts")
	class BuilderInserts {

		/**
		 * The unique-reference API refuses a duplicate-allowing schema on either kind of builder.
		 *
		 * @param scope the scope of the builders
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("setReference refuses a duplicate-allowing schema")
		void shouldRefuseSetReferenceOnDuplicateSchema(@Nonnull Scope scope) {
			final Cardinality cardinality = Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
			seed(scope);
			update(session -> {
				final EntityBuilder initial = session.createNewEntity(OWNER_TYPE, OWNER_PK + 1).setScope(scope);
				final EntityBuilder existing = fetchOwner(session).openForWrite();
				assertThrows(ReferenceAllowsDuplicatesException.class, () -> initial.setReference(LINKS, TARGET_PK));
				assertThrows(ReferenceAllowsDuplicatesException.class, () -> existing.setReference(LINKS, TARGET_PK));
				assertThrows(
					ReferenceAllowsDuplicatesException.class,
					() -> initial.setReference(LINKS, TARGET_TYPE, cardinality, TARGET_PK, ref -> {})
				);
				assertThrows(
					ReferenceAllowsDuplicatesException.class,
					() -> existing.setReference(LINKS, TARGET_TYPE, cardinality, TARGET_PK, ref -> {})
				);
			});
		}

		/**
		 * A predicate miss takes the addition branch on each kind of builder.
		 *
		 * @param scope the scope of the builders
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("setOrUpdateReference refuses a colliding insert after a predicate miss")
		void shouldRefuseCollidingBuilderInsert(@Nonnull Scope scope) {
			final Cardinality cardinality = Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
			seed(scope);
			update(session -> {
				final EntityBuilder initial = session.createNewEntity(OWNER_TYPE, OWNER_PK + 1).setScope(scope)
					.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK));
				assertCollision(assertThrows(
					InvalidMutationException.class,
					() -> initial.setOrUpdateReference(
						LINKS, TARGET_TYPE, cardinality, TARGET_PK,
						ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK)
					).toMutation()
				));
				assertCollision(assertThrows(
					InvalidMutationException.class,
					() -> fetchOwner(session).openForWrite()
						.setOrUpdateReference(
							LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK)
						)
						.toMutation()
				));
			});
		}

		/**
		 * Two array values with equal contents must collide before the initial builder emits a mutation.
		 *
		 * @param scope the scope of the initial builder
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("the initial builder refuses separately supplied equal representative arrays")
		void shouldRefuseEqualRepresentativeArraysInBuilder(@Nonnull Scope scope) {
			defineArrayLinks(false);
			update(session -> {
				final EntityBuilder initial = session.createNewEntity(OWNER_TYPE, OWNER_PK).setScope(scope)
					.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, new Integer[] {FIRST_RANK})
					);
				assertCollision(assertThrows(
					InvalidMutationException.class,
					() -> initial.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, new Integer[] {FIRST_RANK})
					).toMutation()
				), "[[10]]");
			});
		}
	}

	/**
	 * Exercises the mutation emitted by an existing-entity builder.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Builder edits")
	class BuilderEdits {

		/**
		 * Removing a representative value collides with the sibling where that value is already absent.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("removing a representative value cannot leave two null tuples")
		void shouldRefuseBuilderRemovalLeavingNullTuple(@Nonnull Scope scope) {
			seedMissingRank(scope);
			final EntityBuilder builder = read(session -> {
				return fetchOwner(session).openForWrite().updateReferences(
					ref -> Integer.valueOf(FIRST_RANK).equals(ref.getAttribute(RANK)),
					ref -> ref.removeAttribute(RANK)
				);
			});
			assertCollision(assertThrows(InvalidMutationException.class, builder::toMutation), "[null]");
			assertEquals(Arrays.asList(null, FIRST_RANK), ranks());
		}

		/**
		 * Refuses a colliding update before the mutation leaves the builder, whichever edit entry point selects
		 * the reference.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("an edit leaving two duplicates with the same rank is refused by both edit entry points")
		void shouldRefuseEditLeavingTwoDuplicatesWithTheSameRank(@Nonnull Scope scope) {
			seed(scope);

			final List<EntityBuilder> builders = read(session -> {
				return List.of(
					fetchOwner(session).openForWrite().updateReferences(
						ref -> LINKS.equals(ref.getReferenceName())
							&& Integer.valueOf(FIRST_RANK).equals(ref.getAttribute(RANK)),
						ref -> ref.setAttribute(RANK, SECOND_RANK)
					),
					fetchOwner(session).openForWrite().setOrUpdateReference(
						LINKS, TARGET_PK, ref -> Integer.valueOf(FIRST_RANK).equals(ref.getAttribute(RANK)),
						ref -> ref.setAttribute(RANK, SECOND_RANK)
					)
				);
			});

			for (final EntityBuilder builder : builders) {
				assertCollision(assertThrows(InvalidMutationException.class, builder::toMutation));
			}
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
		}

		/**
		 * Allows two edits in one upsert when the references end with distinct values.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("two references can exchange ranks in one upsert")
		void shouldSwapRanksInOneBuilderUpsert(@Nonnull Scope scope) {
			seed(scope);
			final List<ReferenceKey> before = keysOfFirstAndSecondRank();

			update(session -> {
				swapRanks(fetchOwner(session).openForWrite(), before.get(0), before.get(1)).upsertVia(session);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(List.of(before.get(1), before.get(0)), keysOfFirstAndSecondRank());
		}

		/**
		 * Allows a swap after the same builder has initialized the reference bundle by adding a link.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("a reference addition before the swap does not cause a premature refusal")
		void shouldSwapRanksAfterAnotherReferenceWasAdded(@Nonnull Scope scope) {
			seed(scope);
			final List<ReferenceKey> before = keysOfFirstAndSecondRank();

			update(session -> {
				final EntityBuilder builder = fetchOwner(session).openForWrite().setOrUpdateReference(
					LINKS, OTHER_TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, THIRD_RANK)
				);
				swapRanks(builder, before.get(0), before.get(1)).upsertVia(session);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK, THIRD_RANK), ranks());
			assertEquals(List.of(before.get(1), before.get(0)), keysOfFirstAndSecondRank());
		}

		/**
		 * A client that did not fetch the representative values cannot compare the remaining siblings, so the
		 * removal of one of three duplicates must reach the server, which checks the stored values.
		 *
		 * @param overGrpc whether the owner passes through the gRPC conversion before it is edited
		 */
		@ParameterizedTest(name = "over gRPC: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("removing a duplicate does not need the fetched representative values")
		void shouldRemoveDuplicateWhenRepresentativeValuesWereNotFetched(boolean overGrpc) {
			seedThreeRanksWithNote();
			final EntityMutation removal = read(session -> {
				return fetchOwnerForClient(session, overGrpc).openForWrite()
					.removeReference(keyOfRank(session, THIRD_RANK))
					.toMutation()
					.orElseThrow();
			});

			update(session -> {
				session.upsertEntity(removal);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
		}

		/**
		 * A client that fetched only a non-representative attribute edits it on one duplicate, and the server
		 * accepts the edit because the stored representative values stay distinct.
		 *
		 * @param overGrpc whether the owner passes through the gRPC conversion before it is edited
		 */
		@ParameterizedTest(name = "over gRPC: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("editing a duplicate does not need the fetched representative values")
		void shouldEditDuplicateWhenRepresentativeValuesWereNotFetched(boolean overGrpc) {
			seedThreeRanksWithNote();
			final EntityMutation edit = read(session -> {
				final ReferenceKey key = keyOfRank(session, FIRST_RANK);
				return fetchOwnerForClient(session, overGrpc, NOTE).openForWrite()
					.updateReferences(ref -> key.equals(ref.getReferenceKey()), ref -> ref.setAttribute(NOTE, "edited"))
					.toMutation()
					.orElseThrow();
			});

			update(session -> {
				session.upsertEntity(edit);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK, THIRD_RANK), ranks());
			assertEquals("edited", read(session -> {
				return fetchOwner(session).getReference(keyOfRank(session, FIRST_RANK))
					.orElseThrow()
					.getAttribute(NOTE);
			}));
		}

		/**
		 * Seeds three duplicates ranked 10, 20 and 30 on a reference that also has a non-representative note.
		 */
		private void seedThreeRanksWithNote() {
			defineLinks(
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.representative())
					.withAttribute(NOTE, String.class, attr -> attr.nullable())
			);
			seedEntities(Scope.LIVE);
			update(session -> {
				insertReference(session, FIRST_RANK);
				insertReference(session, SECOND_RANK);
				insertReference(session, THIRD_RANK);
			});
		}

		/**
		 * Exchanges the ranks on two references addressed by their stable keys.
		 *
		 * @param builder the owner builder
		 * @param first the key of the reference ranked 10
		 * @param second the key of the reference ranked 20
		 * @return the builder with both edits queued
		 */
		@Nonnull
		private static EntityBuilder swapRanks(
			@Nonnull EntityBuilder builder, @Nonnull ReferenceKey first, @Nonnull ReferenceKey second
		) {
			return builder
				.updateReferences(
					ref -> first.equals(ref.getReferenceKey()), ref -> ref.setAttribute(RANK, SECOND_RANK)
				)
				.updateReferences(
					ref -> second.equals(ref.getReferenceKey()), ref -> ref.setAttribute(RANK, FIRST_RANK)
				);
		}
	}

	/**
	 * Sends mutations directly to the engine and checks the stored result.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Engine upserts")
	class EngineUpserts {

		/**
		 * Exercises the raw removal path independently of the builder's change-set validation.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("a raw attribute removal cannot leave two null tuples")
		void shouldRefuseRawRemovalLeavingNullTuple(@Nonnull Scope scope) {
			seedMissingRank(scope);
			assertRefused("[null]", session -> {
				upsertOwner(
					session,
					new ReferenceAttributeMutation(keyOfRank(session, FIRST_RANK), new RemoveAttributeMutation(RANK))
				);
			});
			assertEquals(Arrays.asList(null, FIRST_RANK), ranks());
		}

		/**
		 * A representative default makes an omitted value collide with an explicit value.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("an omitted representative value collides with the same explicit default")
		void shouldRefuseInsertWithCollidingDefault(@Nonnull Scope scope) {
			defineLinks(
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(
					RANK, Integer.class, attr -> attr.representative().withDefaultValue(SECOND_RANK)
				)
			);
			seedEntities(scope);
			update(session -> insertReference(session, SECOND_RANK));
			assertRefused("[20]", session -> {
				upsertOwner(session, new InsertReferenceMutation(new ReferenceKey(LINKS, TARGET_PK, -1)));
			});
			assertEquals(List.of(SECOND_RANK), ranks());
		}

		/**
		 * Allows a shared representative component until the other component becomes equal too.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("the complete representative tuple determines a collision")
		void shouldRefuseEqualCombinationOfRepresentativeValues(@Nonnull Scope scope) {
			defineLinks(
				Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
				ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.representative())
					.withAttribute(BAND, String.class, attr -> attr.representative())
			);
			seedEntities(scope);
			update(session -> {
				fetchOwner(session).openForWrite()
					.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false,
						ref -> ref.setAttribute(RANK, SECOND_RANK).setAttribute(BAND, "a")
					)
					.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false,
						ref -> ref.setAttribute(RANK, SECOND_RANK).setAttribute(BAND, "b")
					)
					.upsertVia(session);
			});
			assertEquals(List.of(SECOND_RANK, SECOND_RANK), ranks());
			assertRefused("[b, 20]", session -> {
				final ReferenceKey key = fetchOwner(session).getReferences(LINKS, TARGET_PK).stream()
					.filter(ref -> "a".equals(ref.getAttribute(BAND))).findFirst().orElseThrow().getReferenceKey();
				upsertOwner(session, new ReferenceAttributeMutation(key, new UpsertAttributeMutation(BAND, "b")));
			});
			assertEquals(List.of("a", "b"), read(session -> {
				return fetchOwner(session).getReferences(LINKS)
					.stream()
					.map(ref -> ref.<String>getAttribute(BAND))
					.sorted()
					.toList();
			}));
		}

		/**
		 * Raw upserts must compare separate array values by content, whether or not the reference is indexed.
		 *
		 * @param scope the scope of the owner
		 * @param indexed whether the reference and its rank are indexed for filtering
		 */
		@ParameterizedTest(name = "in {0}, indexed: {1}")
		@MethodSource(SCOPES_WITH_FLAG)
		@DisplayName("two separately supplied equal representative arrays collide")
		void shouldRefuseEqualRepresentativeArrays(@Nonnull Scope scope, boolean indexed) {
			defineArrayLinks(indexed);
			seedEntities(scope);
			update(session -> {
				fetchOwner(session).openForWrite().setOrUpdateReference(
					LINKS, TARGET_PK, ref -> false,
					ref -> ref.setAttribute(RANK, new Integer[] {FIRST_RANK, SECOND_RANK})
				).upsertVia(session);
			});
			final ReferenceKey added = new ReferenceKey(LINKS, TARGET_PK, -1);
			assertRefused("[[10, 20]]", session -> {
				upsertOwner(
					session,
					new InsertReferenceMutation(added),
					new ReferenceAttributeMutation(
						added, new UpsertAttributeMutation(RANK, new Integer[] {FIRST_RANK, SECOND_RANK})
					)
				);
			});
			read(session -> {
				final List<ReferenceContract> refs = fetchOwner(session).getReferences(LINKS, TARGET_PK);
				assertEquals(1, refs.size());
				assertArrayEquals(new Integer[] {FIRST_RANK, SECOND_RANK}, refs.getFirst().getAttribute(RANK));
				return null;
			});
		}

		/**
		 * Distinct representative arrays define separate partitions. Removing one reference leaves the owner
		 * findable through the surviving reference.
		 *
		 * @param scope the scope of the owner and target
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("the owner stays findable after one of two indexed references with array ranks is removed")
		void shouldFindOwnerAfterRemovingOneOfTwoArrayDuplicates(@Nonnull Scope scope) {
			defineArrayLinks(true);
			seedEntities(scope);
			final Integer[] kept = {FIRST_RANK, SECOND_RANK};
			final Integer[] removed = {FIRST_RANK, THIRD_RANK};
			update(session -> {
				fetchOwner(session).openForWrite()
					.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, kept))
					.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, removed))
					.upsertVia(session);
			});

			update(session -> {
				final ReferenceKey key = fetchOwner(session).getReferences(LINKS, TARGET_PK).stream()
					.filter(ref -> Arrays.equals(removed, ref.<Integer[]>getAttribute(RANK)))
					.findFirst()
					.orElseThrow()
					.getReferenceKey();
				upsertOwner(session, new RemoveReferenceMutation(key));
			});

			final Query byTarget = query(
				collection(OWNER_TYPE),
				filterBy(referenceHaving(LINKS, entityPrimaryKeyInSet(TARGET_PK)), scope(scope))
			);
			assertTrue(read(session -> session.queryOneEntityReference(byTarget)).isPresent());
			read(session -> {
				final List<ReferenceContract> refs = fetchOwner(session).getReferences(LINKS, TARGET_PK);
				assertEquals(1, refs.size());
				assertArrayEquals(kept, refs.getFirst().getAttribute(RANK));
				return null;
			});
		}

		/**
		 * A reflection defined over existing references can attach to a matching primary without inserting another.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("a reflected insert attaches to an existing matching primary")
		void shouldReuseMatchingPrimaryWhenInsertingMirror(@Nonnull Scope scope) {
			seed(scope);
			defineMirror();
			assertEquals(List.of(), mirrorRanks());

			update(session -> insertMirror(session, SECOND_RANK));

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(List.of(SECOND_RANK), mirrorRanks());
		}

		/**
		 * Cross-entity insert and propagation must leave both sides distinguishable and roll back together.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("mirror inserts and inherited edits respect the same duplicate check")
		void shouldKeepBothEndsAfterRefusingImplicitMirrorChanges(@Nonnull Scope scope) {
			seedMirroredRanks(scope);
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), mirrorRanks());

			assertCollisionOnEitherEnd(assertThrows(
				InvalidMutationException.class, () -> update(session -> insertReference(session, SECOND_RANK))
			), "[20]");
			assertCollisionOnEitherEnd(assertThrows(
				InvalidMutationException.class, () -> update(session -> setRank(session, FIRST_RANK, SECOND_RANK))
			), "[20]");
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), mirrorRanks());

			update(session -> setRank(session, FIRST_RANK, THIRD_RANK));
			assertEquals(List.of(SECOND_RANK, THIRD_RANK), ranks());
			assertEquals(List.of(SECOND_RANK, THIRD_RANK), mirrorRanks());
		}

		/**
		 * An inherited attribute edited on the mirror end propagates to the owner, whose duplicates must stay
		 * distinct as well.
		 *
		 * @param scope the scope of both entities
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("an inherited edit on the mirror end is refused when it makes the duplicates equal")
		void shouldRefuseInheritedEditFromMirrorEnd(@Nonnull Scope scope) {
			seedMirroredRanks(scope);

			assertCollisionOnEitherEnd(assertThrows(
				InvalidMutationException.class,
				() -> update(session -> {
					final ReferenceKey mirror = fetchTarget(session).getReferences(INCOMING_LINKS, OWNER_PK)
						.stream()
						.filter(ref -> Integer.valueOf(FIRST_RANK).equals(ref.getAttribute(RANK)))
						.findFirst()
						.orElseThrow()
						.getReferenceKey();
					session.upsertEntity(new EntityUpsertMutation(
						TARGET_TYPE, TARGET_PK, EntityExistence.MUST_EXIST,
						new ReferenceAttributeMutation(mirror, new UpsertAttributeMutation(RANK, SECOND_RANK))
					));
				})
			), "[20]");

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), mirrorRanks());
		}

		/**
		 * A legacy collision refuses every write touching its target, leaves other targets writable, and is
		 * repaired by removing one of the colliding rows. Demoting the rank only creates that legacy state.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("a legacy collision blocks only its own target until a colliding row is removed")
		void shouldAllowOtherTargetWriteAndThenRepairLegacyCollision(@Nonnull Scope scope) {
			final Cardinality cardinality = Cardinality.ZERO_OR_MORE_WITH_DUPLICATES;
			defineLinks(
				cardinality, ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.representative().nullable())
					.withAttribute(BAND, String.class, attr -> attr.representative())
			);
			seedEntities(scope);
			update(session -> {
				fetchOwner(session).openForWrite()
					.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false,
						ref -> ref.setAttribute(BAND, "a").setAttribute(RANK, FIRST_RANK)
					)
					.setOrUpdateReference(
						LINKS, TARGET_PK, ref -> false,
						ref -> ref.setAttribute(BAND, "a").setAttribute(RANK, SECOND_RANK)
					)
					.upsertVia(session);
			});
			update(session -> {
				session.getEntitySchemaOrThrowException(OWNER_TYPE).openForWrite()
					.withReferenceToEntity(
						LINKS, TARGET_TYPE, cardinality,
						ref -> ref.withAttribute(RANK, Integer.class, attr -> attr.representative(() -> false))
					)
					.updateVia(session);
			});

			assertRefused("[a]", session -> setRank(session, FIRST_RANK, THIRD_RANK));
			update(session -> {
				fetchOwner(session).openForWrite()
					.setOrUpdateReference(LINKS, OTHER_TARGET_PK, ref -> false, ref -> ref.setAttribute(BAND, "a"))
					.upsertVia(session);
			});
			assertEquals(Arrays.asList(null, FIRST_RANK, SECOND_RANK), ranks());
			update(session -> {
				upsertOwner(session, new RemoveReferenceMutation(keyOfRank(session, SECOND_RANK)));
			});

			assertEquals(Arrays.asList(null, FIRST_RANK), ranks());
		}

		/**
		 * Checks the stored ranks and keys after a refused insert, both during warm-up and in an active catalog,
		 * from an instance restarted over the stored data.
		 *
		 * @param scope the scope of the owner
		 * @param live whether the catalog is switched to the transactional mode first
		 */
		@ParameterizedTest(name = "in {0}, live: {1}")
		@MethodSource(SCOPES_WITH_FLAG)
		@DisplayName("a refused insert leaves both stored references in place across a restart")
		void shouldKeepStoredReferencesAfterRefusingRawInsert(@Nonnull Scope scope, boolean live) {
			seed(scope);
			if (live) {
				update(EvitaSessionContract::goLiveAndClose);
			}
			final List<ReferenceKey> before = keysOfFirstAndSecondRank();

			assertRefused("[20]", session -> insertReference(session, SECOND_RANK));
			restart(false);

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(before, keysOfFirstAndSecondRank());
		}

		/**
		 * The traffic recorder must see the refusal as the outcome of the refused upsert.
		 */
		@Test
		@Tag(TRAFFIC_ENGINE)
		@DisplayName("a refused upsert is recorded with its error")
		void shouldRecordRefusedUpsertWithItsError() {
			seed(Scope.LIVE);
			update(EvitaSessionContract::goLiveAndClose);
			restart(true);
			final AtomicReference<UUID> sessionId = new AtomicReference<>();

			assertRefused("[20]", session -> {
				sessionId.set(session.getId());
				insertReference(session, SECOND_RANK);
			});

			final List<MutationContainer> recorded = await()
				.atMost(30, TimeUnit.SECONDS)
				.pollInterval(50, TimeUnit.MILLISECONDS)
				.ignoreExceptionsInstanceOf(IndexNotReady.class)
				.until(() -> readRecordedMutations(sessionId.get()), mutations -> !mutations.isEmpty());
			final MutationContainer upsert = recorded.stream()
				.filter(container -> container.mutation() instanceof EntityUpsertMutation)
				.findFirst()
				.orElseThrow();
			final String error = upsert.finishedWithError();
			assertNotNull(error, "The refused upsert was recorded as successful.");
			assertTrue(error.contains("indistinguishable"), error);
		}

		/**
		 * Refuses a raw attribute edit that leaves two duplicates with the same rank.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("an attribute edit leaving two duplicates with the same rank is refused")
		void shouldRefuseRawAttributeEditLeavingTheSameRank(@Nonnull Scope scope) {
			seed(scope);
			assertRefused("[20]", session -> setRank(session, FIRST_RANK, SECOND_RANK));
			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
		}

		/**
		 * Allows the two references to exchange ranks through raw attribute edits in one upsert.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("two raw attribute edits can exchange ranks in one upsert")
		void shouldSwapRanksInOneRawUpsert(@Nonnull Scope scope) {
			seed(scope);
			final List<ReferenceKey> before = keysOfFirstAndSecondRank();

			update(session -> {
				upsertOwner(
					session,
					new ReferenceAttributeMutation(before.get(0), new UpsertAttributeMutation(RANK, SECOND_RANK)),
					new ReferenceAttributeMutation(before.get(1), new UpsertAttributeMutation(RANK, FIRST_RANK))
				);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertEquals(List.of(before.get(1), before.get(0)), keysOfFirstAndSecondRank());
		}

		/**
		 * Only the final state of an upsert counts, so a duplicate may be replaced by a new reference with the same
		 * rank in one upsert.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("an upsert may remove a duplicate and insert another with the same rank")
		void shouldAcceptRemovalAndInsertOfTheSameTupleInOneUpsert(@Nonnull Scope scope) {
			seed(scope);
			final ReferenceKey removed = read(session -> keyOfRank(session, SECOND_RANK));
			final ReferenceKey added = new ReferenceKey(LINKS, TARGET_PK, -1);

			update(session -> {
				upsertOwner(
					session,
					new RemoveReferenceMutation(removed),
					new InsertReferenceMutation(added),
					new ReferenceAttributeMutation(added, new UpsertAttributeMutation(RANK, SECOND_RANK))
				);
			});

			assertEquals(List.of(FIRST_RANK, SECOND_RANK), ranks());
			assertNotEquals(removed, read(session -> keyOfRank(session, SECOND_RANK)));
		}

		/**
		 * Allows the insert of a third reference with a distinct rank.
		 *
		 * @param scope the scope of the owner
		 */
		@ParameterizedTest(name = "in {0}")
		@EnumSource(Scope.class)
		@DisplayName("a third reference with a distinct rank is accepted")
		void shouldAcceptDistinctThirdReference(@Nonnull Scope scope) {
			seed(scope);

			update(session -> insertReference(session, THIRD_RANK));

			assertEquals(List.of(FIRST_RANK, SECOND_RANK, THIRD_RANK), ranks());
		}

		/**
		 * The check is scoped to one target, so references to different targets may share a rank whether or not
		 * the reference allows duplicates.
		 *
		 * @param scope the scope of the owner
		 * @param duplicates whether the reference allows duplicates
		 */
		@ParameterizedTest(name = "in {0}, duplicates allowed: {1}")
		@MethodSource(SCOPES_WITH_FLAG)
		@DisplayName("references to different targets can share the same rank")
		void shouldAllowSameRankOnDifferentTargets(@Nonnull Scope scope, boolean duplicates) {
			defineIndexedRankLinks(
				duplicates ? Cardinality.ZERO_OR_MORE_WITH_DUPLICATES : Cardinality.ZERO_OR_MORE
			);
			seedEntities(scope);
			update(session -> {
				fetchOwner(session).openForWrite()
					.setOrUpdateReference(LINKS, TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, FIRST_RANK))
					.setOrUpdateReference(
						LINKS, OTHER_TARGET_PK, ref -> false, ref -> ref.setAttribute(RANK, SECOND_RANK)
					)
					.upsertVia(session);
			});

			update(session -> {
				fetchOwner(session).openForWrite()
					.updateReferences(
						ref -> TARGET_PK == ref.getReferencedPrimaryKey(), ref -> ref.setAttribute(RANK, SECOND_RANK)
					)
					.upsertVia(session);
			});

			assertEquals(List.of(SECOND_RANK, SECOND_RANK), ranks());
		}

		/**
		 * Seeds a reflected reference whose owner holds two duplicates ranked 10 and 20, both mirrored.
		 *
		 * @param scope the scope of both entities
		 */
		private void seedMirroredRanks(@Nonnull Scope scope) {
			defineIndexedRankLinks(Cardinality.ZERO_OR_MORE_WITH_DUPLICATES);
			defineMirror();
			seedEntities(scope);
			update(session -> {
				insertReference(session, FIRST_RANK);
				insertReference(session, SECOND_RANK);
			});
		}

		/**
		 * Inserts a mirror of the owner on the target through the target's builder.
		 *
		 * @param session the write session
		 * @param rank the inherited rank of the mirror
		 */
		private static void insertMirror(@Nonnull EvitaSessionContract session, int rank) {
			fetchTarget(session).openForWrite()
				.setOrUpdateReference(INCOMING_LINKS, OWNER_PK, ref -> false, ref -> ref.setAttribute(RANK, rank))
				.upsertVia(session);
		}
	}
}
