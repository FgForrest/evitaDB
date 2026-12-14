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

package io.evitadb.externalApi.certificate;

import com.linecorp.armeria.common.TlsKeyPair;
import io.evitadb.core.executor.PlanRecordingExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.CertificateOptions;
import io.evitadb.externalApi.configuration.CertificatePath;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.TimeUnit;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.SECURITY;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Verifies the periodic certificate check of {@link CertificateService}.
 *
 * The check runs on a fixed-rate timer, which suppresses every later run once one run throws. The tests run the
 * planned check themselves, on a scheduler that never fires it on its own.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Certificate service")
@Tag(EXTERNAL_API)
@Tag(SECURITY)
class CertificateServiceTest implements EvitaTestSupport {
	/**
	 * Folder holding the certificate and the private key of a test.
	 */
	private static final String SUBDIR_NAME = "certificateServiceTest";
	/**
	 * Executor recording the periodic check; it never runs a task on its own.
	 */
	private PlanRecordingExecutor executor;

	/**
	 * Starts every test from an empty certificate folder and a fresh executor.
	 *
	 * @throws IOException when the folder cannot be emptied
	 */
	@BeforeEach
	void setUp() throws IOException {
		cleanTestSubDirectory(SUBDIR_NAME);
		this.executor = new PlanRecordingExecutor();
	}

	/**
	 * Stops the executor and removes the certificate folder.
	 *
	 * @throws IOException when the folder cannot be removed
	 */
	@AfterEach
	void tearDown() throws IOException {
		this.executor.shutdownNow();
		cleanTestSubDirectory(SUBDIR_NAME);
	}

	/**
	 * A key that cannot be loaded for a single check - here a missing one - must neither end the periodic check nor
	 * replace the certificates already in use, and the next check must load the key once it is back.
	 *
	 * @throws IOException when the certificate files cannot be prepared
	 */
	@Test
	@DisplayName("Should keep checking for modified certificates after a check failed to load the key")
	void shouldKeepWatchingAfterAFailedReload() throws IOException {
		final Path folder = Files.createDirectories(getPathInTargetDirectory(SUBDIR_NAME));
		generateTestCertificate(folder.toString());
		final Path certificate = folder.resolve(getGeneratedOtherCertificateFileName());
		final Path privateKey = folder.resolve(getGeneratedOtherCertificateKeyFileName());
		final byte[] privateKeyContent = Files.readAllBytes(privateKey);
		final CertificateService certificateService = new CertificateService(
			ApiOptions.builder()
				.certificate(
					CertificateOptions.builder()
						.generateAndUseSelfSigned(false)
						.folderPath(folder.toString())
						.build()
				)
				.build(),
			true,
			new CertificatePath(certificate.toString(), privateKey.toString(), null),
			new Scheduler(this.executor)
		);
		final Runnable check = this.executor.getFirstPlanned();
		final TlsKeyPair loadedAtStart = certificateService.getTlsKeyPair();

		// the check compares modification times only: the certificate, a minute ahead, is the change to load
		final FileTime change = FileTime.fromMillis(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1));
		Files.delete(privateKey);
		Files.setLastModifiedTime(certificate, change);
		assertDoesNotThrow(check::run, "a check that fails to reload must not end the periodic check");
		assertSame(loadedAtStart, certificateService.getTlsKeyPair(), "the loaded certificates must stay in use");

		// the key comes back no newer than the change the failed check saw, and the certificate stays as it was, so
		// only a check that did not record the failed attempt's time still finds the change to load
		Files.write(privateKey, privateKeyContent);
		Files.setLastModifiedTime(privateKey, change);
		check.run();
		assertNotSame(
			loadedAtStart, certificateService.getTlsKeyPair(), "the next check must retry the change it failed to load"
		);
	}
}
