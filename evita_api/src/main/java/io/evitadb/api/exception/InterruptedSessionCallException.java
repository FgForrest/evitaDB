/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.api.exception;

import io.evitadb.exception.EvitaError;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.NotMonitored;

import javax.annotation.Nonnull;
import java.io.Serial;

/**
 * The thread running a session call was interrupted. The engine cannot distinguish request cancellation, a timeout,
 * shutdown, or the caller interrupting its own thread. The caller has the context to decide whether to report an error.
 *
 * The exception is excluded from error monitoring because an interrupt can be part of normal operation. It extends
 * {@link GenericEvitaInternalError} so that embedded callers catching {@link EvitaError}, {@link EvitaInternalError}
 * or {@link GenericEvitaInternalError} around a session call keep catching it, which an unchecked wrapper outside
 * that hierarchy, such as {@link java.util.concurrent.CompletionException}, would escape.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@NotMonitored
public final class InterruptedSessionCallException extends GenericEvitaInternalError {
	@Serial private static final long serialVersionUID = -2826065319726536856L;

	/**
	 * Wraps the checked interruption with a private message naming the session method and a public message that does
	 * not.
	 *
	 * @param methodName the name of the interrupted session method
	 * @param cause the checked interruption thrown while running the method
	 */
	public InterruptedSessionCallException(@Nonnull String methodName, @Nonnull InterruptedException cause) {
		super("The session call " + methodName + " was interrupted.", "The session call was interrupted.", cause);
	}
}
