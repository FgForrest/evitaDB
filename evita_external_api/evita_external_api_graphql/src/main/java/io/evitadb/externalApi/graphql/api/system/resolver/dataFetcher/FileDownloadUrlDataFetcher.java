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

package io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher;

import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.util.Objects;

/**
 * Resolves the URL the contents of a file (the source of the field) are downloaded from - a path absolute to the
 * server, next to the GraphQL system API the request came to. GraphQL cannot transfer binary data, so the contents are
 * served by a plain HTTP route.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class FileDownloadUrlDataFetcher implements DataFetcher<String> {
	/**
	 * Path of the file download route relative to the system API, `%s` stands for the id of the file.
	 */
	private static final String DOWNLOAD_PATH = "/files/%s/content";
	private static final FileDownloadUrlDataFetcher INSTANCE = new FileDownloadUrlDataFetcher();

	/**
	 * Returns the shared instance - the fetcher is stateless.
	 *
	 * @return the instance
	 */
	@Nonnull
	public static FileDownloadUrlDataFetcher getInstance() {
		return INSTANCE;
	}

	@Nonnull
	@Override
	public String get(DataFetchingEnvironment environment) {
		final FileForFetch file = Objects.requireNonNull(environment.getSource());
		final ServiceRequestContext requestContext = environment.getGraphQlContext()
			.get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);
		String apiPath = requestContext == null ? "" : requestContext.path();
		if (apiPath.endsWith("/")) {
			apiPath = apiPath.substring(0, apiPath.length() - 1);
		}
		return apiPath + DOWNLOAD_PATH.formatted(file.fileId());
	}
}
