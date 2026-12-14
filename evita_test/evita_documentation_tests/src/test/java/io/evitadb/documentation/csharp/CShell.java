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

package io.evitadb.documentation.csharp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.documentation.Environment;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.GenericEvitaInternalError;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.evitadb.utils.Assert.isTrue;
import static java.util.Optional.ofNullable;

/**
 * CShell is a wrapper around the C# query validator executable. It downloads the executable if it is not present in the
 * temporary folder (or uses a locally built one, see {@link #LOCAL_VALIDATOR_PROPERTY}) and provides a method for
 * executing C# code and fetching its results. The results are returned as a string messages from which the actual
 * results are parsed.
 */
@Slf4j
public class CShell {
	/**
	 * Path to the C# query validator folder locates in a system temp folder.
	 */
	private static final Path VALIDATOR_TEMP_FOLDER_PATH = Path.of(
		System.getProperty("java.io.tmpdir"),
		"evita-query-validator"
	);
	/**
	 * Path to the C# query validator executable downloaded from the latest GitHub release.
	 */
	private static final String DOWNLOADED_VALIDATOR_PATH = Path.of(
		VALIDATOR_TEMP_FOLDER_PATH.toString(), "Validator" +
			getExtensionForOs()
	).toString();
	/**
	 * Name of the system property that switches the tests to a locally built C# query validator, so changes
	 * in the C# client can be verified against the documentation before they are released. The value is either:
	 *
	 * - a directory - the C# client repository root or its `EvitaDB.QueryValidator` project directory; the
	 * validator is then published from it (`dotnet publish`) for the runtime of the host machine, or
	 * - a file - an already published validator executable, which is used as is.
	 *
	 * Nothing is downloaded or deleted in either case. The environment variable
	 * {@link #LOCAL_VALIDATOR_ENV_VARIABLE} is the alternative (the system property wins when both are set);
	 * it is the simpler choice when the tests run in a forked JVM (Maven Surefire, IDE run configurations).
	 */
	public static final String LOCAL_VALIDATOR_PROPERTY = "evita.csharp.validator";
	/**
	 * Environment variable alternative of {@link #LOCAL_VALIDATOR_PROPERTY}.
	 */
	public static final String LOCAL_VALIDATOR_ENV_VARIABLE = "EVITA_CSHARP_VALIDATOR";
	/**
	 * Name of the C# query validator project (and of its directory inside the C# client repository).
	 */
	private static final String VALIDATOR_PROJECT_NAME = "EvitaDB.QueryValidator";
	/**
	 * Value of {@link #LOCAL_VALIDATOR_PROPERTY} / {@link #LOCAL_VALIDATOR_ENV_VARIABLE}, or null when the latest
	 * GitHub release should be downloaded.
	 */
	@Nullable
	private static final Path LOCAL_VALIDATOR_SOURCE = resolveLocalValidatorSource();
	/**
	 * Path to the C# query validator executable that is actually executed - resolved lazily, because using
	 * a local validator may require publishing it first.
	 */
	@Nullable
	private static volatile String validatorPath;
	/**
	 * Lock guarding the lazy resolution of {@link #validatorPath}, so that test files running in parallel download
	 * or publish the validator only once.
	 */
	private static final Lock VALIDATOR_PATH_LOCK = new ReentrantLock();
	/**
	 * Regex that removes any control characters from the C# code (characters which starts with `\`).
	 */
	private static final Pattern COMPILE = Pattern.compile("\\p{C}");

	/**
	 * Profile of the documentation that is currently being tested - either localhost or the default; the latter represents
	 * evita demo instance.
	 */
	private final Environment profile;

	/**
	 * Constructor for CShell. It resolves the C# query validator executable - downloads it if it is not present in
	 * the temporary folder, or publishes / locates the locally built one (see {@link #LOCAL_VALIDATOR_PROPERTY}).
	 *
	 * @param profile documentation environment whose evitaDB server the examples query - `localhost` for
	 *                {@link Environment#LOCALHOST}, the evitaDB demo server otherwise
	 */
	public CShell(@Nonnull Environment profile) {
		this.profile = profile;
		getValidatorPath();
	}

	/**
	 * Returns the path of the C# query validator executable - the locally built one when
	 * {@link #LOCAL_VALIDATOR_PROPERTY} / {@link #LOCAL_VALIDATOR_ENV_VARIABLE} is set, the downloaded latest
	 * GitHub release otherwise (downloading it when it is not present yet). Only the first call resolves the path,
	 * later calls return the cached one without locking.
	 *
	 * @return path of the validator executable to run
	 */
	@Nonnull
	private static String getValidatorPath() {
		final String resolvedPath = validatorPath;
		if (resolvedPath != null) {
			return resolvedPath;
		}
		VALIDATOR_PATH_LOCK.lock();
		try {
			String path = validatorPath;
			if (path == null) {
				if (LOCAL_VALIDATOR_SOURCE == null) {
					if (!Files.exists(Paths.get(DOWNLOADED_VALIDATOR_PATH))) {
						downloadValidator();
					}
					path = DOWNLOADED_VALIDATOR_PATH;
				} else {
					path = resolveLocalValidator(LOCAL_VALIDATOR_SOURCE);
				}
				validatorPath = path;
			}
			return path;
		} finally {
			VALIDATOR_PATH_LOCK.unlock();
		}
	}

	/**
	 * Method for executing C# code and fetching its results.
	 *
	 * @param command        C# code that should be executed
	 * @param outputFormat   should contain `json` or `md` based on the expected output format
	 * @param sourceVariable specifies JSON path to the starting point (inner json structure) of the results that should be
	 *                       verified
	 * @return string representation of the results
	 * @throws CsharpExecutionException   if the C# code throws an exception
	 * @throws CsharpCompilationException if the C# code fails to compile
	 */
	@Nonnull
	public String evaluate(String command, @Nonnull String outputFormat, @Nullable String sourceVariable) throws
		CsharpExecutionException, CsharpCompilationException {
		final ProcessBuilder processBuilder = getProcessBuilder(command, outputFormat, sourceVariable, this.profile);
		final StringBuilder actualOutput = new StringBuilder(64);
		try {
			// Start the process
			final Process process = processBuilder.start();

			// Read the output of the process
			final BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
			String line;
			while ((line = reader.readLine()) != null) {
				if (isErrorLine(line)) {
					throw new CsharpExecutionException(line);
				} else {
					actualOutput.append(line).append("\n");
				}
			}

			if (!actualOutput.isEmpty()) {
				actualOutput.setLength(actualOutput.length() - "\n".length());
			}

			// Wait for the process to complete
			try {
				int exitCode = process.waitFor();
				if (exitCode != 0) {
					throw new CsharpCompilationException("Compilation failed");
				}
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		} catch (UnsupportedOperationException | IOException e) {
			throw new IllegalStateException(e);
		}
		return actualOutput.toString();
	}

	/**
	 * Decides whether a line printed by the validator reports a failure of the executed C# code. Only the start of
	 * the line is matched, so query results that merely contain the words `Error` or `Exception` are not mistaken
	 * for a failure.
	 *
	 * @param line single line of the validator output (standard output merged with the error output)
	 * @return true if the line starts with `Error:`, `Exception:` or `Unhandled exception` (the prefix the .NET
	 * runtime prints for an uncaught exception)
	 */
	private static boolean isErrorLine(@Nonnull String line) {
		return line.startsWith("Error:")
			|| line.startsWith("Exception:")
			|| line.startsWith("Unhandled exception");
	}

	/**
	 * Method for downloading the latest, os-specific version of C# query validator executable.
	 */
	private static void downloadValidator() {
		if (!VALIDATOR_TEMP_FOLDER_PATH.toFile().exists()) {
			try {
				Files.createDirectory(VALIDATOR_TEMP_FOLDER_PATH);
			} catch (IOException e) {
				throw new GenericEvitaInternalError("Failed to create temporary folder for C# query validator.");
			}
		}
		final Path zipPath = Paths.get(VALIDATOR_TEMP_FOLDER_PATH.toString(), "Validator.zip");

		final String zipUrl = new GithubLatestAssetUrlFetcher().fetchAssetUrl("Validator" + (getOsSuffix()) + ".zip");
		log.info("Downloading C# query validator from {} to {}", zipUrl, zipPath);
		try (InputStream in = new URL(zipUrl).openStream()) {
			Files.copy(in, Paths.get(zipPath.toUri()), StandardCopyOption.REPLACE_EXISTING);
			unzip(zipPath.toString(), VALIDATOR_TEMP_FOLDER_PATH.toString());
			if (!isWindows()) {
				setExecutablePermission();
			}
		} catch (IOException ex) {
			throw new GenericEvitaInternalError("Failed to download C# query validator.", ex);
		}
	}

	/**
	 * Method for unzipping downloaded C# query validator executable scope.
	 *
	 * @param zipPath path to the zip file that should be unzipped
	 * @param destDir path to the destination directory where the zip file should be unzipped
	 * @throws IOException if the scope cannot be unzipped
	 */
	private static void unzip(@Nonnull String zipPath, @Nonnull String destDir) throws IOException {
		final File dir = new File(destDir);
		// create output directory if it doesn't exist
		if (!dir.exists()) {
			//noinspection ResultOfMethodCallIgnored
			dir.mkdirs();
		}
		final FileInputStream fis;
		//buffer for read and write data to file
		final byte[] buffer = new byte[1024];
		try {
			fis = new FileInputStream(zipPath);
			final ZipInputStream zis = new ZipInputStream(fis);
			ZipEntry ze = zis.getNextEntry();
			while (ze != null) {
				final String fileName = ze.getName();
				final Path targetPath = Path.of(destDir, fileName).normalize();
				isTrue(targetPath.startsWith(destDir), "Zip file contains files outside the target directory.");

				final File newFile = targetPath.toFile();
				//create directories for subdirectories in zip
				//noinspection ResultOfMethodCallIgnored
				new File(newFile.getParent()).mkdirs();
				final FileOutputStream fos = new FileOutputStream(newFile);
				int len;
				while ((len = zis.read(buffer)) > 0) {
					fos.write(buffer, 0, len);
				}
				fos.close();
				//close this ZipEntry
				zis.closeEntry();
				ze = zis.getNextEntry();
			}
			//close last ZipEntry
			zis.closeEntry();
			zis.close();
			fis.close();
		} catch (IOException e) {
			throw new GenericEvitaInternalError("Failed to unzip C# query validator executable.", e);
		}
	}

	/**
	 * On Unix-based systems, it's necessary to set executable permission on the downloaded C# query validator executable.
	 */
	private static void setExecutablePermission() {
		try {
			ProcessBuilder processBuilder = new ProcessBuilder("chmod", "+x", DOWNLOADED_VALIDATOR_PATH);
			processBuilder.start();
		} catch (IOException e) {
			throw new GenericEvitaInternalError(
				"Failed to set executable permission on C# query validator executable.");
		}
	}

	/**
	 * Method for creating {@link ProcessBuilder} for executing C# query validator executable.
	 *
	 * @param command        C# code that should be executed
	 * @param outputFormat   should contain `json` or `md` based on the expected output format
	 * @param sourceVariable specifies JSON path to the starting point (inner json structure) of the results that should be
	 *                       verified, or null when the output snippet names none (the argument is then not passed)
	 * @param profile        documentation environment - `localhost` is queried for {@link Environment#LOCALHOST},
	 *                       `demo.evitadb.io` otherwise
	 * @return properly set up {@link ProcessBuilder} for executing C# query validator executable that redirects errors
	 * encountered during the execution to the standard output
	 */
	@Nonnull
	private static ProcessBuilder getProcessBuilder(
		@Nonnull String command, @Nonnull String outputFormat, @Nullable String
			sourceVariable, @Nonnull Environment profile
	) {
		final ProcessBuilder processBuilder;
		final String commandToSend = COMPILE.matcher(isWindows() ? command.replace("\"", "\\\"") : command).replaceAll(
			"");
		final String host = profile.equals(Environment.LOCALHOST) ? "localhost" : "demo.evitadb.io";
		if (sourceVariable == null) {
			processBuilder = new ProcessBuilder(getValidatorPath(), commandToSend, host, outputFormat);
		} else {
			processBuilder = new ProcessBuilder(getValidatorPath(), commandToSend, host, outputFormat, sourceVariable);
		}

		// Redirect the standard output to be read by the Java application
		processBuilder.redirectErrorStream(true);
		return processBuilder;
	}

	/**
	 * Upon terminating CShell instance, nothing should happen here, since the C# query validator executable is shared
	 * and reused between tests. Therefore, we clear the downloaded query validator in CsharpExecutable static constructor.
	 */
	public void close() {
		// do nothing, we clear the downloaded query validator in CsharpExecutable static constructor
	}

	/**
	 * Deletes the downloaded C# query validator executable.
	 */
	public static void clearDownloadedValidator() {
		if (LOCAL_VALIDATOR_SOURCE != null) {
			// a local validator is in use - the downloaded one is irrelevant and the local one is not ours to delete
			return;
		}
		try {
			Files.deleteIfExists(Paths.get(DOWNLOADED_VALIDATOR_PATH));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Reads {@link #LOCAL_VALIDATOR_PROPERTY} (or {@link #LOCAL_VALIDATOR_ENV_VARIABLE}).
	 *
	 * @return absolute, normalized path the system property (or, when it is not set, the environment variable)
	 * points to; null when neither is set or the value is blank, meaning the latest GitHub release is downloaded
	 */
	@Nullable
	private static Path resolveLocalValidatorSource() {
		final String value = ofNullable(System.getProperty(LOCAL_VALIDATOR_PROPERTY))
			.orElseGet(() -> System.getenv(LOCAL_VALIDATOR_ENV_VARIABLE));
		return value == null || value.isBlank() ? null : Path.of(value.trim()).toAbsolutePath().normalize();
	}

	/**
	 * Turns the configured local validator source into an executable path: a file is used as is, a directory
	 * (C# client repository root or the validator project directory) is published for the host runtime first.
	 *
	 * @param source absolute path of either an already published validator executable or a directory holding
	 *               the validator project (see {@link #findValidatorProject(Path)})
	 * @return path of the validator executable to run
	 * @throws io.evitadb.exception.EvitaInvalidUsageException if the resulting file does not exist or is not
	 *                                                         executable
	 */
	@Nonnull
	private static String resolveLocalValidator(@Nonnull Path source) {
		final Path executable;
		if (Files.isDirectory(source)) {
			executable = publishLocalValidator(findValidatorProject(source));
		} else {
			executable = source;
		}
		isTrue(
			Files.isRegularFile(executable) && Files.isExecutable(executable),
			"Locally built C# query validator `" + executable + "` (configured via `" + LOCAL_VALIDATOR_PROPERTY +
				"` / `" + LOCAL_VALIDATOR_ENV_VARIABLE + "`) does not exist or is not executable."
		);
		log.info("Using locally built C# query validator {}", executable);
		return executable.toString();
	}

	/**
	 * Locates the validator project file in the passed directory - either the C# client repository root or
	 * the validator project directory itself.
	 *
	 * @param directory C# client repository root, or the `EvitaDB.QueryValidator` project directory inside it
	 * @return path of the `EvitaDB.QueryValidator.csproj` project file
	 * @throws GenericEvitaInternalError if neither of the two locations holds the project file
	 */
	@Nonnull
	private static Path findValidatorProject(@Nonnull Path directory) {
		final String projectFile = VALIDATOR_PROJECT_NAME + ".csproj";
		for (Path candidate : List.of(
			directory.resolve(projectFile),
			directory.resolve(VALIDATOR_PROJECT_NAME).resolve(projectFile)
		)) {
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}
		throw new GenericEvitaInternalError(
			"Directory `" + directory + "` configured via `" + LOCAL_VALIDATOR_PROPERTY + "` / `" +
				LOCAL_VALIDATOR_ENV_VARIABLE + "` contains neither `" + projectFile + "` nor `" +
				VALIDATOR_PROJECT_NAME + "/" + projectFile + "`."
		);
	}

	/**
	 * Publishes the validator project as a single-file executable for the runtime of the host machine (the
	 * same way the C# client release does it) and returns the path of the published executable. The `dotnet`
	 * CLI must be on the `PATH`; publishing is incremental, so repeated runs are cheap.
	 *
	 * @param project path of the `EvitaDB.QueryValidator.csproj` project file to publish
	 * @return path of the published executable inside the `evita-query-validator/local-{runtime identifier}` folder
	 * of the system temp folder; the caller verifies that it exists
	 * @throws GenericEvitaInternalError if `dotnet publish` cannot be started, fails or is interrupted
	 */
	@Nonnull
	private static Path publishLocalValidator(@Nonnull Path project) {
		final String runtimeIdentifier = getDotnetRuntimeIdentifier();
		final Path outputDirectory = VALIDATOR_TEMP_FOLDER_PATH.resolve("local-" + runtimeIdentifier);
		final List<String> command = List.of(
			"dotnet", "publish", project.toString(),
			"-c", "Release",
			"-r", runtimeIdentifier,
			"--self-contained", "false",
			"-p:PublishSingleFile=true",
			"-o", outputDirectory.toString()
		);
		log.info("Publishing local C# query validator: {}", String.join(" ", command));
		try {
			final Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
			final String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			final int exitCode = process.waitFor();
			if (exitCode != 0) {
				throw new GenericEvitaInternalError(
					"Publishing the local C# query validator failed (exit code " + exitCode + "):\n" +
						output
				);
			}
		} catch (IOException e) {
			throw new GenericEvitaInternalError(
				"Failed to run `dotnet publish` for the local C# query validator - is the .NET SDK on the PATH?", e
			);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GenericEvitaInternalError("Interrupted while publishing the local C# query validator.", e);
		}
		return outputDirectory.resolve("Validator" + getExtensionForOs());
	}

	/**
	 * Returns the .NET runtime identifier of the host machine (`win-x64`, `osx-arm64`, `linux-x64`, ...).
	 *
	 * @return runtime identifier composed of `win`, `osx` or `linux` and `x64` or `arm64`
	 * @throws GenericEvitaInternalError if the CPU architecture is neither x64 nor arm64
	 */
	@Nonnull
	private static String getDotnetRuntimeIdentifier() {
		final String os = getOsName();
		final String osPart = os.contains("win") ? "win" : os.contains("mac") ? "osx" : "linux";
		final String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
		final String archPart = switch (arch) {
			case "amd64", "x86_64", "x64" -> "x64";
			case "aarch64", "arm64" -> "arm64";
			default -> throw new GenericEvitaInternalError(
				"Unsupported CPU architecture `" + arch + "` for publishing the local C# query validator - " +
					"publish it manually and point `" + LOCAL_VALIDATOR_PROPERTY + "` at the executable."
			);
		};
		return osPart + "-" + archPart;
	}

	/**
	 * Returns the name of the current operating system, lower-cased for case-insensitive matching.
	 *
	 * @return lower-cased value of the `os.name` system property, or an empty string when it is not set
	 */
	@Nonnull
	private static String getOsName() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
	}

	/**
	 * Helper method that returns information whether the current OS is Windows.
	 *
	 * @return true if the current OS is Windows
	 */
	private static boolean isWindows() {
		return getOsName().contains("win");
	}

	/**
	 * Returns the OS-specific suffix of the validator asset name in the C# client GitHub release
	 * (`Validator-win.zip`, `Validator-mac.zip`, `Validator.zip`).
	 *
	 * @return `-win` on Windows, `-mac` on macOS, an empty string on Linux and any other system
	 */
	@Nonnull
	private static String getOsSuffix() {
		final String os = getOsName();

		if (os.contains("win")) {
			return "-win";
		}
		if (os.contains("mac")) {
			return "-mac";
		}
		return ""; // Linux and other operating systems
	}

	/**
	 * Helper method that adds extension to the C# query validator executable file name based on the current OS.
	 *
	 * @return correct filename with appropriate extension
	 */
	private static String getExtensionForOs() {
		return isWindows() ? ".exe" : "";
	}

	/**
	 * Finds URL of an asset with a given name from GitHub release.
	 *
	 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
	 */
	private static class GithubLatestAssetUrlFetcher {
		/**
		 * GitHub REST API endpoint returning the latest release of the C# client.
		 */
		private static final String GITHUB_RELEASE_API_URL_TEMPLATE =
			"https://api.github.com/repos/FgForrest/evitaDB-C-Sharp-client/releases/latest";
		/**
		 * Parses the release JSON returned by the GitHub API.
		 */
		private final ObjectMapper objectMapper = new ObjectMapper();
		/**
		 * HTTP client for the GitHub API; follows redirects.
		 */
		private final HttpClient httpClient = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.build();

		/**
		 * Finds the download URL of the named asset in the latest release of the C# client.
		 *
		 * @param assetName exact file name of the release asset, e.g. `Validator-win.zip`
		 * @return browser download URL of the asset
		 * @throws EvitaInternalError if the release cannot be fetched or parsed, or has no asset of that name
		 */
		@Nonnull
		public String fetchAssetUrl(@Nonnull String assetName) throws EvitaInternalError {
			final Map<String, Object> release = fetchRelease();
			return findAsset(release, assetName);
		}

		/**
		 * Fetches the latest release of the C# client from the GitHub REST API.
		 *
		 * @return release JSON parsed into a map, with release attributes as keys
		 * @throws EvitaInternalError if the request fails or the response is not valid JSON
		 */
		@Nonnull
		private Map<String, Object> fetchRelease() throws EvitaInternalError {
			final HttpRequest releaseRequest = HttpRequest.newBuilder(URI.create(GITHUB_RELEASE_API_URL_TEMPLATE))
				.GET()
				.build();

			final HttpResponse<String> releaseResponse;
			try {
				releaseResponse = this.httpClient.send(
					releaseRequest,
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
				);
			} catch (IOException | InterruptedException e) {
				throw new GenericEvitaInternalError("Could not find GitHub release: ", e);
			}

			try {
				//noinspection unchecked
				return (Map<String, Object>) this.objectMapper.readValue(releaseResponse.body(), Map.class);
			} catch (JsonProcessingException e) {
				throw new GenericEvitaInternalError("Could not parse GitHub release: ", e);
			}
		}

		/**
		 * Picks the named asset from a release and returns its download URL.
		 *
		 * @param release   release JSON parsed into a map, as returned by {@link #fetchRelease()}
		 * @param assetName exact file name of the asset to find
		 * @return value of the asset's `browser_download_url` attribute
		 * @throws EvitaInternalError if the release has no assets or none of them has the given name
		 */
		@Nonnull
		private static String findAsset(@Nonnull Map<String, Object> release, @Nonnull String assetName) throws
			EvitaInternalError {
			//noinspection unchecked
			final List<Map<String, Object>> assets = (List<Map<String, Object>>) release.get("assets");
			if (assets == null || assets.isEmpty()) {
				throw new GenericEvitaInternalError("No assets found in GitHub release.");
			}

			final Map<String, Object> asset = assets.stream()
				.filter(it -> assetName.equals(it.get("name")))
				.findFirst()
				.orElseThrow(() -> new GenericEvitaInternalError("Asset not found in GitHub release."));

			return (String) asset.get("browser_download_url");
		}
	}
}
