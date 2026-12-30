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

package io.evitadb.tools.smoke;

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.util.Util;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.observability.agent.ErrorMonitor;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.shared.kryo.VersionedKryoFactory;

import java.util.concurrent.atomic.AtomicInteger;

import static io.evitadb.api.query.QueryConstraints.attributeContent;

/**
 * Checks the shaded server in a fresh JVM. Surefire cannot exercise premain or guarantee which Kryo
 * factory runs first because both the bootstrap class loader and Kryo's access strategy are JVM-wide.
 */
public final class ServerRuntimeSmoke {
	/**
	 * Exercise versioned Kryo first, followed by all three monitoring hooks.
	 *
	 * @param args unused command line arguments
	 */
	public static void main(String[] args) {
		final Kryo versioned = VersionedKryoFactory.createKryo(1L);
		if (Util.unsafe || !versioned.isRegistrationRequired() || !KryoFactory.createKryo().isRegistrationRequired()) {
			throw new AssertionError("Expected registered Kryo serializers with Unsafe disabled");
		}
		if (ErrorMonitor.class.getClassLoader() != null) {
			throw new AssertionError("The error monitor must be visible to the bootstrap loader");
		}
		final AtomicInteger jvm = new AtomicInteger();
		final AtomicInteger internal = new AtomicInteger();
		final AtomicInteger client = new AtomicInteger();
		ErrorMonitor.setJavaErrorConsumer(error -> jvm.incrementAndGet());
		ErrorMonitor.setEvitaErrorConsumer(error -> internal.incrementAndGet());
		ErrorMonitor.setClientErrorConsumer(error -> client.incrementAndGet());
		new StackOverflowError("Monitoring probe");
		new EvitaInternalError("Monitoring probe") {};
		new EvitaInvalidUsageException("Monitoring probe");
		if (jvm.get() != 1 || internal.get() != 1 || client.get() != 1) {
			throw new AssertionError("Unexpected counts " + jvm + ", " + internal + ", " + client);
		}
		verifyStorage();
	}

	/**
	 * Exercise the same jar in embedded mode before Armeria initializes its shaded JCTools.
	 * The launcher supplies an empty working directory for this process.
	 */
	private static void verifyStorage() {
		final EvitaConfiguration configuration = EvitaConfiguration.builder().build();
		try (final Evita evita = new Evita(configuration)) {
			evita.defineCatalog("smoke")
				.withEntitySchema(
					"Product",
					schema -> schema.withoutGeneratedPrimaryKey()
						.withAttribute("code", String.class, attribute -> attribute.filterable())
				)
				.updateViaNewSession(evita);
			evita.updateCatalog("smoke", EvitaSessionContract::goLiveAndClose);
			evita.updateCatalog("smoke", session -> {
				session.createNewEntity("Product", 1).setAttribute("code", "one").upsertVia(session);
			});
		}
		try (final Evita evita = new Evita(configuration)) {
			evita.waitUntilFullyInitialized();
			final String code = evita.queryCatalog("smoke", session -> {
				return session.getEntity("Product", 1, attributeContent("code")).orElseThrow().getAttribute("code");
			});
			if (!"one".equals(code)) {
				throw new AssertionError("Unexpected value after storage restart " + code);
			}
		}
	}
}
