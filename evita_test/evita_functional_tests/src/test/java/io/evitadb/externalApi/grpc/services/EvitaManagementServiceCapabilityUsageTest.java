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

package io.evitadb.externalApi.grpc.services;

import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.dataType.Scope;
import io.evitadb.utils.VersionUtils.SemVer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Checks the compatibility filter against the enum vocabulary released in v2026.3.0.
 */
@Tag(FULLTEXT)
@Tag(GRPC)
@Tag(MANAGEMENT)
@DisplayName("Management capability usage compatibility filter")
@SuppressWarnings("removal")
class EvitaManagementServiceCapabilityUsageTest {
	private static final OffsetDateTime OBSERVED_SINCE = OffsetDateTime.parse("2026-12-17T00:00:00Z");
	private static final List<SchemaCapabilityUsageStatistics> RELEASED_ROWS = List.of(
		row(ElementKind.ATTRIBUTE, Capability.FILTERABLE),
		row(ElementKind.ATTRIBUTE, Capability.SUBSTRING_ACCELERATED),
		row(ElementKind.SORTABLE_COMPOUND, Capability.SORTABLE),
		row(ElementKind.ATTRIBUTE, Capability.UNIQUE),
		row(ElementKind.REFERENCE, Capability.FACETED),
		row(ElementKind.REFERENCE, Capability.INDEXED),
		row(ElementKind.REFERENCE, Capability.BUCKETED),
		row(ElementKind.ENTITY, Capability.HIERARCHICAL),
		row(ElementKind.ENTITY, Capability.PRICED)
	);
	private static final List<SchemaCapabilityUsageStatistics> UNSUPPORTED_ROWS = List.of(
		row(ElementKind.ATTRIBUTE, Capability.SEARCHABLE),
		// Pair a new kind with a released capability to exercise the kind check independently.
		row(ElementKind.ASSOCIATED_DATA, Capability.FILTERABLE),
		row(ElementKind.ASSOCIATED_DATA, Capability.SEARCHABLE)
	);
	// unsupported rows come first, between released rows and last, so a filter that drops a released row around them
	// or reorders the rest fails
	private static final List<SchemaCapabilityUsageStatistics> ALL_ROWS = Stream.of(
		Stream.of(UNSUPPORTED_ROWS.get(0)),
		RELEASED_ROWS.subList(0, 4).stream(),
		Stream.of(UNSUPPORTED_ROWS.get(1)),
		RELEASED_ROWS.subList(4, RELEASED_ROWS.size()).stream(),
		Stream.of(UNSUPPORTED_ROWS.get(2))
	).flatMap(Function.identity()).toList();

	/** Keeps every released value and requires both enums to be supported. */
	@ParameterizedTest
	@ValueSource(strings = {"2026.3.0", "2026.3.4", "2026.3-SNAPSHOT", "2026.4.0", "2025.12.0"})
	@DisplayName("Keeps only released enum values for every client older than 2027.1")
	void shouldKeepReleasedRowsWhenClientVersionIsOlder(@Nonnull String version) {
		assertEquals(
			RELEASED_ROWS, EvitaManagementService.filterCapabilityUsageForClient(ALL_ROWS, SemVer.fromString(version))
		);
	}

	/** The unfiltered path returns the complete input list directly. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"2027.1.0", "2027.1-SNAPSHOT", "2027.2.0", "2028.1.0"})
	@DisplayName("Returns the original list for a current, newer or absent version")
	void shouldKeepEveryRowWhenClientVersionIsCurrentOrAbsent(@Nullable String version) {
		final SemVer clientVersion = version == null ? null : SemVer.fromString(version);
		assertSame(ALL_ROWS, EvitaManagementService.filterCapabilityUsageForClient(ALL_ROWS, clientVersion));
	}

	/** An older client asking for an empty listing receives an empty one. */
	@Test
	@DisplayName("Returns an empty list for an empty listing and an older client")
	void shouldReturnEmptyListWhenListingIsEmpty() {
		assertEquals(
			List.of(), EvitaManagementService.filterCapabilityUsageForClient(List.of(), SemVer.fromString("2026.3.0"))
		);
	}

	/** An older client receives no row at all when the listing holds only values it cannot convert. */
	@Test
	@DisplayName("Returns an empty list when an older client cannot convert any row")
	void shouldReturnEmptyListWhenNoRowIsSupported() {
		assertEquals(
			List.of(),
			EvitaManagementService.filterCapabilityUsageForClient(UNSUPPORTED_ROWS, SemVer.fromString("2026.3.0"))
		);
	}

	/** Creates a usage row with the enum values under test. */
	@Nonnull
	private static SchemaCapabilityUsageStatistics row(@Nonnull ElementKind kind, @Nonnull Capability capability) {
		return new SchemaCapabilityUsageStatistics(
			"product", kind, null, "field", capability, Scope.LIVE, 0, 0, null, null, OBSERVED_SINCE, true
		);
	}
}
