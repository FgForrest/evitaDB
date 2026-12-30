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

package io.evitadb.externalApi.grpc.certificate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/**
 * Checks a certificate chain against two trust managers in order. The fallback runs only when the first manager
 * rejects the chain. For TLS handshakes, each manager receives the original socket or engine so it can enforce
 * endpoint identification and other connection-specific constraints.
 */
public class TrustManagerDelegate extends X509ExtendedTrustManager {
	private final X509TrustManager mainTrustManager;
	private final X509TrustManager fallbackTrustManager;

	/**
	 * Combines two sources of trust. Managers that only implement X509TrustManager can participate in checks
	 * without connection context. A TLS handshake requires a manager able to validate with that context.
	 *
	 * @param mainTrustManager first trust manager to validate the chain
	 * @param fallbackTrustManager trust manager to try after a certificate rejection
	 */
	public TrustManagerDelegate(
		@Nonnull X509TrustManager mainTrustManager,
		@Nonnull X509TrustManager fallbackTrustManager
	) {
		this.mainTrustManager = mainTrustManager;
		this.fallbackTrustManager = fallbackTrustManager;
	}

	@Override
	public void checkClientTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType
	) throws CertificateException {
		try {
			this.mainTrustManager.checkClientTrusted(chain, authType);
		} catch (CertificateException ignored) {
			this.fallbackTrustManager.checkClientTrusted(chain, authType);
		}
	}

	@Override
	public void checkClientTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType,
		@Nullable Socket socket
	) throws CertificateException {
		try {
			requireExtended(this.mainTrustManager).checkClientTrusted(chain, authType, socket);
		} catch (CertificateException ignored) {
			requireExtended(this.fallbackTrustManager).checkClientTrusted(chain, authType, socket);
		}
	}

	@Override
	public void checkClientTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType,
		@Nullable SSLEngine engine
	) throws CertificateException {
		try {
			requireExtended(this.mainTrustManager).checkClientTrusted(chain, authType, engine);
		} catch (CertificateException ignored) {
			requireExtended(this.fallbackTrustManager).checkClientTrusted(chain, authType, engine);
		}
	}

	@Override
	public void checkServerTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType
	) throws CertificateException {
		try {
			this.mainTrustManager.checkServerTrusted(chain, authType);
		} catch (CertificateException ignored) {
			this.fallbackTrustManager.checkServerTrusted(chain, authType);
		}
	}

	@Override
	public void checkServerTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType,
		@Nullable Socket socket
	) throws CertificateException {
		try {
			requireExtended(this.mainTrustManager).checkServerTrusted(chain, authType, socket);
		} catch (CertificateException ignored) {
			requireExtended(this.fallbackTrustManager).checkServerTrusted(chain, authType, socket);
		}
	}

	@Override
	public void checkServerTrusted(
		@Nonnull X509Certificate[] chain,
		@Nonnull String authType,
		@Nullable SSLEngine engine
	) throws CertificateException {
		try {
			requireExtended(this.mainTrustManager).checkServerTrusted(chain, authType, engine);
		} catch (CertificateException ignored) {
			requireExtended(this.fallbackTrustManager).checkServerTrusted(chain, authType, engine);
		}
	}

	@Nonnull
	@Override
	public X509Certificate[] getAcceptedIssuers() {
		return this.fallbackTrustManager.getAcceptedIssuers();
	}

	/**
	 * Refuses a context-free check where the caller supplied a socket or engine for endpoint verification.
	 *
	 * @param manager the trust manager selected for this validation attempt
	 * @return the manager able to perform a check with the connection context
	 * @throws CertificateException if the manager cannot verify with the connection context
	 */
	@Nonnull
	private static X509ExtendedTrustManager requireExtended(@Nonnull X509TrustManager manager)
		throws CertificateException {
		if (manager instanceof final X509ExtendedTrustManager extended) {
			return extended;
		}
		throw new CertificateException("The trust manager does not support connection-aware certificate validation.");
	}
}
