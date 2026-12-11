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


package io.evitadb.driver;

import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import io.evitadb.api.EvitaManagementContract;
import io.evitadb.api.functional.fulltext.PrimitiveArrayWalkthroughTextStep;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.PhaseDefinitions;
import io.evitadb.core.Evita;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.EvitaManagementServiceGrpc.EvitaManagementServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.GrpcTraceAnalyzerRequest;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.VersionUtils.SemVer;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.util.Locale;

import static io.evitadb.api.requestResponse.schema.analysis.AnalysisSteps.*;
import static io.evitadb.test.TestTags.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises `traceAnalyzer` through the real Java driver and gRPC server. */
@Tag(DRIVER)
@Tag(MANAGEMENT)
@Tag(FULLTEXT)
@ExtendWith(EvitaParameterResolver.class)
@DisplayName("Client traceAnalyzer management")
class EvitaClientAnalyzerWalkthroughTest {

	private static final String DATA_SET = "AnalyzerWalkthroughDataSet";
	private static final String CUSTOM_ANALYZER = "related";

	/**
	 * Declares a custom analyzer and synonym resource before the dataset becomes read-only.
	 *
	 * @param session the dataset's schema writer
	 */
	@DataSet(value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE},
		readOnly = true, destroyAfterClass = true)
	void initDataSet(@Nonnull EvitaSessionContract session) {
		session.getCatalogSchema().openForWrite()
			.withFulltextResource("equivalents", synonymList(synonymGroup("running", "walking")))
			.withFulltextAnalyzer(CUSTOM_ANALYZER, a -> a.words(lowercase(), synonyms(resource("equivalents"))))
			.withFulltextAnalyzer("joined", a -> a.text(removeCharacters("-")).words(lowercase()))
			.withFulltextLanguage("en", l -> l.wordNumberSplit())
			.withFulltextAnalyzer("joined-separators", a -> a.text(textStep(
				PrimitiveArrayWalkthroughTextStep.NAME,
				parameter(PrimitiveArrayWalkthroughTextStep.SEPARATORS, new int[]{'-', '_'})
			)).words(lowercase()))
			.updateVia(session);
	}

	/** Compares real embedded and remote results and verifies remote validation. */
	@Nested
	@DisplayName("TraceAnalyzer calls over gRPC")
	class ClientWalkthroughCalls {

		/**
		 * Record equality includes the declared steps and their array-valued parameters.
		 *
		 * @param evita the embedded engine hosting the catalog
		 * @param evitaClient the Java client connected to the gRPC server
		 * @param catalogName the dataset catalog
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Returns the embedded result for built-in, HTML and custom analyzers")
		void shouldReturnEmbeddedResultWhenCalledThroughClient(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract embedded = evita.management();
			final EvitaManagementContract client = evitaClient.management();
			final String englishText = "The Runner's leather jackets";
			assertEquals(
				embedded.traceAnalyzer(catalogName, "text", Locale.ENGLISH, englishText, null),
				client.traceAnalyzer(catalogName, "text", Locale.ENGLISH, englishText, null)
			);
			final String htmlText = "<b>The coat</b>";
			final AnalyzerWalkthrough englishHtml =
				client.traceAnalyzer(catalogName, "html-text", Locale.ENGLISH, htmlText, null);
			assertEquals(embedded.traceAnalyzer(catalogName, "html-text", Locale.ENGLISH, htmlText, null), englishHtml);
			assertEquals(
				new PhaseDefinitions(Locale.ROOT, Locale.ENGLISH, Locale.ENGLISH), englishHtml.phaseDefinitions()
			);
			assertEquals(
				embedded.traceAnalyzer(catalogName, CUSTOM_ANALYZER, Locale.ENGLISH, "running", "walking"),
				client.traceAnalyzer(catalogName, CUSTOM_ANALYZER, Locale.ENGLISH, "running", "walking")
			);
		}

		/** A language can supply splitting alone or a base analyzer can supply words alone. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Returns the three definition sources for mixed chains over gRPC")
		void shouldReportEachDefinitionWhenTracingMixedChainsRemotely(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract embedded = evita.management();
			final EvitaManagementContract client = evitaClient.management();
			final AnalyzerWalkthrough joined =
				client.traceAnalyzer(catalogName, "joined", Locale.ENGLISH, "iPhone15", null);
			assertEquals(embedded.traceAnalyzer(catalogName, "joined", Locale.ENGLISH, "iPhone15", null), joined);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ENGLISH, Locale.ROOT), joined.phaseDefinitions());
			assertEquals(wordNumberSplit(), joined.indexSide().splittingRows().getLast().step());

			final Locale czech = Locale.of("cs");
			final AnalyzerWalkthrough html = client.traceAnalyzer(catalogName, "html-text", czech, "<b>boty</b>", null);
			assertEquals(embedded.traceAnalyzer(catalogName, "html-text", czech, "<b>boty</b>", null), html);
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, czech), html.phaseDefinitions());
		}

		/** A primitive array declared through the embedded schema keeps its type over gRPC. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Keeps primitive step parameters in the embedded and remote results")
		void shouldKeepPrimitiveArrayWhenReturningEmbeddedDeclaration(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final AnalyzerWalkthrough embedded = evita.management().traceAnalyzer(
				catalogName, "joined-separators", Locale.ENGLISH, "Co-at_", null
			);
			final AnalyzerWalkthrough remote = evitaClient.management().traceAnalyzer(
				catalogName, "joined-separators", Locale.ENGLISH, "Co-at_", null
			);
			assertEquals("Coat", embedded.indexSide().textRows().getFirst().text());
			assertEquals(embedded, remote);
			assertArrayEquals(new int[]{'-', '_'}, assertInstanceOf(int[].class,
				remote.indexSide().textRows().getFirst().step().parameters()
					.get(PrimitiveArrayWalkthroughTextStep.SEPARATORS)));
		}

		/**
		 * An absent wrapper reuses the index sample and an empty wrapper value produces no search words.
		 *
		 * @param evita the embedded engine hosting the catalog
		 * @param evitaClient the Java client connected to the gRPC server
		 * @param catalogName the dataset catalog
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Keeps an omitted search sample distinct from an explicitly empty one")
		void shouldKeepMissingSearchTextApartFromEmptyWhenCalledThroughClient(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract embedded = evita.management();
			final EvitaManagementContract client = evitaClient.management();
			final AnalyzerWalkthrough missing =
				client.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", null);
			final AnalyzerWalkthrough empty =
				client.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", "");
			assertEquals(embedded.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", null), missing);
			assertEquals(embedded.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", ""), empty);
			assertEquals("coat", missing.searchSide().normalizedText());
			assertFalse(missing.searchWords().isEmpty());
			assertEquals("", empty.searchSide().normalizedText());
			assertTrue(empty.searchWords().isEmpty());
		}

		/**
		 * The client restores the base usage exception and retains the public server message.
		 *
		 * @param evita the embedded engine hosting the catalog
		 * @param evitaClient the Java client connected to the gRPC server
		 * @param catalogName the dataset catalog
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Preserves server messages for unknown names and over-limit text")
		void shouldReportServerErrorsWhenCalledThroughClient(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract embedded = evita.management();
			final EvitaManagementContract client = evitaClient.management();
			final EvitaInvalidUsageException adjacent = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> client.listCapabilityUsage("missing", null));
			assertEquals(
				assertThrows(EvitaInvalidUsageException.class, () -> embedded.listCapabilityUsage("missing", null))
					.getPublicMessage(),
				adjacent.getPublicMessage()
			);
			final String longText = "x".repeat(1_001);
			assertEquals(
				assertThrows(EvitaInvalidUsageException.class,
					() -> embedded.traceAnalyzer("missing", "text", Locale.ENGLISH, "coat", null))
					.getPublicMessage(),
				assertThrowsExactly(EvitaInvalidUsageException.class,
					() -> client.traceAnalyzer("missing", "text", Locale.ENGLISH, "coat", null)).getMessage()
			);
			assertEquals(
				assertThrows(EvitaInvalidUsageException.class,
					() -> embedded.traceAnalyzer(catalogName, "missing", Locale.ENGLISH, "coat", null))
					.getPublicMessage(),
				assertThrowsExactly(EvitaInvalidUsageException.class,
					() -> client.traceAnalyzer(catalogName, "missing", Locale.ENGLISH, "coat", null))
					.getMessage()
			);
			assertEquals(
				assertThrows(EvitaInvalidUsageException.class,
					() -> embedded.traceAnalyzer(catalogName, "text", Locale.ENGLISH, longText, null))
					.getPublicMessage(),
				assertThrowsExactly(EvitaInvalidUsageException.class,
					() -> client.traceAnalyzer(catalogName, "text", Locale.ENGLISH, longText, null))
					.getMessage()
			);
		}

		/**
		 * The shared decoder also recovers the original message and code for an existing management call.
		 *
		 * @param evita the embedded engine hosting the catalog
		 * @param evitaClient the Java client connected to the gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Retains the full public message and server code for a multiline capability error")
		void shouldPreserveServerErrorWhenCapabilityCatalogNameSpansLines(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient
		) {
			final String missingCatalog = "missing\nname";
			final EvitaInvalidUsageException embedded = assertThrows(EvitaInvalidUsageException.class,
				() -> evita.management().listCapabilityUsage(missingCatalog, null));
			final EvitaInvalidUsageException remote = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> evitaClient.management().listCapabilityUsage(missingCatalog, null));
			assertTrue(embedded.getPublicMessage().contains(missingCatalog));
			assertEquals(embedded.getPublicMessage(), remote.getPublicMessage());
			assertEquals(embedded.getErrorCode(), remote.getErrorCode());
		}

		/** Multiline server messages and the original-word limit survive the driver boundary. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Keeps multiline analyzer errors and the search word-limit refusal")
		void shouldPreservePublicMessageWhenAnalyzerNameSpansLinesOrWordLimitIsExceeded(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract embedded = evita.management();
			final EvitaManagementContract client = evitaClient.management();
			final String analyzer = "missing\r\nanalyzer";
			final EvitaInvalidUsageException embeddedMissing = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> embedded.traceAnalyzer(catalogName, analyzer, Locale.ENGLISH, "coat", null));
			final EvitaInvalidUsageException remoteMissing = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> client.traceAnalyzer(catalogName, analyzer, Locale.ENGLISH, "coat", null));
			assertEquals(embeddedMissing.getPublicMessage(), remoteMissing.getPublicMessage());
			assertEquals(embeddedMissing.getErrorCode(), remoteMissing.getErrorCode());

			final String search = "x ".repeat(256);
			final EvitaInvalidUsageException embeddedLimit = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> embedded.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", search));
			final EvitaInvalidUsageException remoteLimit = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> client.traceAnalyzer(catalogName, "text", Locale.ENGLISH, "coat", search));
			assertTrue(remoteLimit.getPublicMessage().contains("search text has 256 words"));
			assertEquals(embeddedLimit.getPublicMessage(), remoteLimit.getPublicMessage());
		}

		/** The client must reject locally when a Java locale loses data during language-tag conversion. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a locale whose country is lost during language-tag conversion")
		void shouldRefuseBeforeCallWhenLocaleDoesNotRoundTrip(@Nonnull EvitaClient evitaClient) {
			final Locale locale = Locale.of("en", "USA");
			final EvitaInvalidUsageException error = assertThrowsExactly(EvitaInvalidUsageException.class,
				() -> evitaClient.management().traceAnalyzer(
					"missing", "text", locale, "coat", null
				));
			assertEquals("The locale `en_USA` cannot round-trip through its language tag `en`.",
				error.getPublicMessage());
		}

		/** Bare and regional Czech requests both use the same words definition. */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Returns the Czech words definition for bare and regional Czech locales over gRPC")
		void shouldReportWordsDefinitionWhenTracingCzechRemotely(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final Locale czech = Locale.of("cs");
			final PhaseDefinitions definitions = new PhaseDefinitions(Locale.ROOT, Locale.ROOT, czech);
			for (final Locale requested : new Locale[]{czech, Locale.forLanguageTag("cs-CZ")}) {
				final AnalyzerWalkthrough embedded =
					evita.management().traceAnalyzer(catalogName, "text", requested, "formaty", null);
				final AnalyzerWalkthrough remote =
					evitaClient.management().traceAnalyzer(catalogName, "text", requested, "formaty", null);
				assertEquals(embedded, remote);
				assertEquals(requested, remote.locale());
				assertEquals(definitions, remote.phaseDefinitions());
			}
		}

		/**
		 * French can select the fallback over the wire, while invalid language tags are refused.
		 *
		 * @param evita the embedded engine hosting the catalog
		 * @param evitaClient the Java client connected to the gRPC server
		 * @param catalogName the dataset catalog
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Uses the all-languages definition for French and refuses invalid wire locales")
		void shouldFallBackToAllLanguagesWhenCalledThroughClient(
			@Nonnull Evita evita, @Nonnull EvitaClient evitaClient, @Nonnull String catalogName
		) {
			final EvitaManagementContract client = evitaClient.management();
			final AnalyzerWalkthrough remote =
				client.traceAnalyzer(catalogName, "text", Locale.FRENCH, "LE iPhone15", null);
			assertEquals(
				evita.management().traceAnalyzer(catalogName, "text", Locale.FRENCH, "LE iPhone15", null), remote
			);
			assertEquals(Locale.FRENCH, remote.locale());
			assertEquals(new PhaseDefinitions(Locale.ROOT, Locale.ROOT, Locale.ROOT), remote.phaseDefinitions());
			for (final Locale rejected : new Locale[]{Locale.ROOT, Locale.forLanguageTag("zz")}) {
				final EvitaInvalidUsageException error = assertThrowsExactly(EvitaInvalidUsageException.class,
					() -> client.traceAnalyzer(catalogName, "text", rejected, "coat", null));
				assertEquals("The value `" + rejected.toLanguageTag() +
					"` cannot be converted to the type `java.util.Locale`!", error.getMessage());
			}
		}

		/**
		 * A raw gRPC client can omit the locale message and receives a usage error.
		 *
		 * @param server the server hosting the gRPC endpoint
		 * @param catalogName the dataset catalog
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refuses a request with an absent locale")
		void shouldRefuseMissingLocaleWhenCalledThroughGrpc(
			@Nonnull EvitaServer server, @Nonnull String catalogName
		) {
			final GrpcClientBuilder client = TestGrpcClientBuilderCreator.getBuilder(
				new ClientSessionInterceptor(
					EvitaClientConfiguration.builder().build().clientId(), new SemVer(2026, 3)
				),
				server.getExternalApiServer()
			);
			final EvitaManagementServiceBlockingStub stub = client.build(EvitaManagementServiceBlockingStub.class);
			final GrpcTraceAnalyzerRequest request = GrpcTraceAnalyzerRequest.newBuilder()
				.setCatalogName(catalogName)
				.setAnalyzerName("text")
				.setIndexText("coat")
				.build();
			try (final ClientFactory factory =
					 ClientFactory.ofDefault().clientBuilderParams(stub).options().factory()) {
				final StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
					() -> stub.traceAnalyzer(request));
				assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
				assertTrue(error.getMessage().contains("Tracing an analyzer requires a locale."));
			}
		}
	}
}
