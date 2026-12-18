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

package io.evitadb.externalApi.graphql.api.catalog;

import graphql.ExecutionResult;
import graphql.GraphQLContext;
import graphql.execution.ExecutionContext;
import graphql.execution.instrumentation.Instrumentation;
import graphql.execution.instrumentation.InstrumentationContext;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimplePerformantInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationExecuteOperationParameters;
import graphql.execution.instrumentation.parameters.InstrumentationExecutionParameters;
import graphql.language.OperationDefinition;
import graphql.language.OperationDefinition.Operation;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.graphql.exception.GraphQLInternalError;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.util.concurrent.CompletableFuture;

import static graphql.execution.instrumentation.SimpleInstrumentationContext.noOp;
import static graphql.execution.instrumentation.SimpleInstrumentationContext.whenCompleted;

/**
 * GraphQL {@link Instrumentation} which is responsible for managing lifecycle of {@link EvitaSessionContract} during
 * query execution.
 *
 * It creates correct type of session at the beginning of execution depending on input type (query/mutation).
 * After execution, it closes the session. When the result contains an error, or the execution ends with an exception
 * instead of a result, all changes of the request are rolled back.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@Slf4j
@NotThreadSafe
@RequiredArgsConstructor
public class EvitaSessionManagingInstrumentation extends SimplePerformantInstrumentation {

    @Nonnull
    private final Evita evita;
    @Nonnull
    private final String catalogName;

	@Override
	@Nonnull
	public InstrumentationContext<ExecutionResult> beginExecution(
		InstrumentationExecutionParameters parameters, InstrumentationState state
	) {
		return whenCompleted((executionResult, throwable) -> {
			// graphql-java skips `instrumentExecutionResult` when there is no result
			if (throwable != null) {
				rollBackAndCloseSession(parameters.getGraphQLContext());
			}
		});
	}

    @Override
    @Nullable
    public InstrumentationContext<ExecutionResult> beginExecuteOperation(InstrumentationExecuteOperationParameters parameters,
                                                                         InstrumentationState state) {
        final ExecutionContext executionContext = parameters.getExecutionContext();
        final Operation operation = executionContext.getOperationDefinition().getOperation();

        final EvitaSessionContract evitaSession;
        if (operation == OperationDefinition.Operation.QUERY || operation == OperationDefinition.Operation.SUBSCRIPTION) {
            evitaSession = this.evita.createReadOnlySession(this.catalogName);
        } else if (operation == OperationDefinition.Operation.MUTATION) {
            evitaSession = this.evita.createReadWriteSession(this.catalogName);
        } else {
            throw new GraphQLInternalError("Operation `" + operation + "` is currently not supported by evitaDB GraphQL API.");
        }
        executionContext.getGraphQLContext().put(GraphQLContextKey.EVITA_SESSION, evitaSession);

        return noOp();
    }

    @Nonnull
    @Override
    public CompletableFuture<ExecutionResult> instrumentExecutionResult(ExecutionResult executionResult,
                                                                        InstrumentationExecutionParameters parameters,
                                                                        InstrumentationState state) {
		final GraphQLContext context = parameters.getGraphQLContext();
		if (!executionResult.getErrors().isEmpty()) {
			rollBackAndCloseSession(context);
		} else {
			final EvitaSessionContract evitaSession = context.get(GraphQLContextKey.EVITA_SESSION);
			if (evitaSession != null) {
				try {
					evitaSession.close();
				} catch (RuntimeException ex) {
					// the client got no error, so it must learn that its changes were not stored, and the reason for it
					throw ex.getCause() instanceof EvitaInvalidUsageException reason ? reason : ex;
				} finally {
					context.delete(GraphQLContextKey.EVITA_SESSION);
				}
			}
		}

		return CompletableFuture.completedFuture(executionResult);
	}

	/**
	 * Closes the session of a failed request without storing its changes. The client gets the error the request ended
	 * with, so a failure of the close is only logged.
	 *
	 * @param context context of the request, it holds no session when the request failed before its operation started
	 */
	private static void rollBackAndCloseSession(@Nonnull GraphQLContext context) {
		final EvitaSessionContract evitaSession = context.get(GraphQLContextKey.EVITA_SESSION);
		if (evitaSession != null) {
			try {
				// the engine may have closed the session already, and there is no transaction in warm-up
				if (evitaSession.isActive() && evitaSession.isTransactionOpen()) {
					evitaSession.setRollbackOnly();
				}
				evitaSession.close();
			} catch (RollbackException ignored) {
				// expected, the changes are not to be stored
			} catch (RuntimeException ex) {
				log.error("Failed to close the GraphQL request session.", ex);
			} finally {
				context.delete(GraphQLContextKey.EVITA_SESSION);
			}
		}
	}
}
