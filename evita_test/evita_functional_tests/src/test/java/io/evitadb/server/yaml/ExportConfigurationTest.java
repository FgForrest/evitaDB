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

package io.evitadb.server.yaml;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.evitadb.api.configuration.ExportOptions;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.export.s3.configuration.S3ExportOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.SERVER;
import static org.junit.jupiter.api.Assertions.*;

/** Verify that immutable export configurations can be loaded without reflective writes. */
@Tag(SERVER)
@Tag(MANAGEMENT)
@DisplayName("Immutable export configuration")
class ExportConfigurationTest {
	private final YAMLMapper mapper = YAMLMapper.builder()
		.disable(MapperFeature.ALLOW_FINAL_FIELDS_AS_MUTATORS)
		.addHandler(new SpecialConfigInputFormatsHandler())
		.build();

	/**
	 * An omitted enable flag allows selection by priority.
	 *
	 * @throws IOException on invalid YAML
	 */
	@Test
	@DisplayName("Filesystem options keep omitted defaults and accept an explicit zero")
	void shouldKeepDefaultsForOmittedOptions() throws IOException {
		final FileSystemExportOptions options = this.mapper.readValue(
			"directory: backups\nsizeLimitBytes: 0", FileSystemExportOptions.class
		);
		assertNull(options.getEnabled());
		assertEquals(Path.of("backups"), options.getDirectory());
		assertEquals(0L, options.getSizeLimitBytes());
		assertEquals(ExportOptions.DEFAULT_HISTORY_EXPIRATION_SECONDS, options.getHistoryExpirationSeconds());
	}

	/**
	 * The timeout uses milliseconds while the retention period uses seconds.
	 *
	 * @throws IOException on invalid YAML
	 */
	@Test
	@DisplayName("S3 options preserve units and an explicit disable flag")
	void shouldConvertS3ConfigurationUnits() throws IOException {
		final S3ExportOptions options = this.mapper.readValue(
			"""
				enabled: false
				requestTimeoutInMillis: 5s
				historyExpirationSeconds: 2d
				sizeLimitBytes: 8MB
				bucket: backups
				""",
			S3ExportOptions.class
		);
		assertEquals(Boolean.FALSE, options.getEnabled());
		assertEquals("backups", options.getBucket());
		assertEquals(5_000L, options.getRequestTimeoutInMillis());
		assertEquals(172_800L, options.getHistoryExpirationSeconds());
		assertEquals(8_388_608L, options.getSizeLimitBytes());
	}
}
