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

package io.evitadb.externalApi.http;

import com.linecorp.armeria.common.HttpStatus;

import javax.annotation.Nonnull;
import java.io.InputStream;

/**
 * Response representing {@link HttpStatus#OK} with a binary body streamed from a file - typically a backup archive
 * downloaded from the export storage.
 *
 * The stream must already be **open** when the response is created. Everything that should reach the client as an
 * HTTP status - a missing file, a failure to open it on object storage - has to happen before the response headers
 * are written, which is when {@link EndpointHandler} starts consuming this response. A failure in the middle of the
 * stream can only cut the body short, which the client recognizes by the `Content-Length` not being reached.
 *
 * {@link EndpointHandler} closes the stream once it is fully sent, when the transfer fails, and when the client
 * disconnects.
 *
 * @param inputStream   open stream of the file contents
 * @param contentType   media type of the file
 * @param contentLength size of the file (bytes)
 * @param fileName      name the client should save the file under (sent in `Content-Disposition`)
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public record StreamedFileEndpointResponse(
	@Nonnull InputStream inputStream,
	@Nonnull String contentType,
	long contentLength,
	@Nonnull String fileName
) implements EndpointResponse {
}
