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

package io.evitadb.export.s3;

import io.evitadb.export.s3.ExportS3Service.NotificationKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import static io.evitadb.export.s3.ExportS3Service.classifyNotification;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.EXPORT;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the export cache operation selected for each S3 notification name.
 */
@DisplayName("S3 notification classification")
@Tag(CONTRACT)
@Tag(EXPORT)
class S3NotificationClassificationTest {

	/**
	 * Concrete creation events all trigger a cache refresh for the object.
	 */
	@ParameterizedTest
	@ValueSource(strings = {
		"s3:ObjectCreated:Put", "s3:ObjectCreated:CompleteMultipartUpload", "s3:ObjectCreated:Copy"
	})
	@DisplayName("Should create or update a cache entry for a concrete creation event")
	void shouldCreateOrUpdateWhenEventCreatesObject(@Nonnull String eventName) {
		assertEquals(NotificationKind.CREATE_OR_UPDATE, classifyNotification(eventName), eventName);
	}

	/**
	 * A deletion or delete marker triggers removal from the cache.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"s3:ObjectRemoved:Delete", "s3:ObjectRemoved:DeleteMarkerCreated"})
	@DisplayName("Should remove a cache entry for a concrete removal event")
	void shouldRemoveWhenEventRemovesObject(@Nonnull String eventName) {
		assertEquals(NotificationKind.REMOVE, classifyNotification(eventName), eventName);
	}

	/**
	 * Access events and missing names do not affect the cache.
	 */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "s3:ObjectAccessed:Get")
	@DisplayName("Should ignore unrelated or missing event names")
	void shouldIgnoreWhenEventNameIsUnrelatedOrMissing(@Nullable String eventName) {
		assertEquals(NotificationKind.IGNORE, classifyNotification(eventName));
	}

	/**
	 * Subscription wildcards are classified by their prefixes if passed to the classifier.
	 */
	@ParameterizedTest
	@CsvSource({"s3:ObjectCreated:*, CREATE_OR_UPDATE", "s3:ObjectRemoved:*, REMOVE"})
	@DisplayName("Should classify subscription wildcards by their prefixes")
	void shouldClassifyByPrefixWhenNameIsSubscriptionWildcard(
		@Nonnull String eventName,
		@Nonnull NotificationKind expected
	) {
		assertEquals(expected, classifyNotification(eventName));
	}
}
