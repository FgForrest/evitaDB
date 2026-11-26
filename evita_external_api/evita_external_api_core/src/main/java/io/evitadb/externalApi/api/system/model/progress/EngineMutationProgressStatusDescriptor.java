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

package io.evitadb.externalApi.api.system.model.progress;

import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;

import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nonNull;
import static io.evitadb.externalApi.api.model.PrimitivePropertyDataTypeDescriptor.nullable;

/**
 * Descriptor of the current status of an engine operation read by polling. It has the shape of the messages of the
 * progress stream ({@link EngineMutationProgressChangeDescriptor}) and adds the outcome of a failed operation, which
 * the stream reports as an error instead of a message.
 *
 * Note: this descriptor has static structure.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
public interface EngineMutationProgressStatusDescriptor extends EngineMutationProgressChangeDescriptor {

	PropertyDescriptor FAILED = PropertyDescriptor.builder()
		.name("failed")
		.description("""
			Whether the operation has failed. Its error code and public message are then filled in.
			""")
		.type(nonNull(Boolean.class))
		.build();
	PropertyDescriptor ERROR_CODE = PropertyDescriptor.builder()
		.name("errorCode")
		.description("""
			Error code of the failure. Null unless the operation failed with an error that carries one.
			""")
		.type(nullable(String.class))
		.build();
	PropertyDescriptor PUBLIC_MESSAGE = PropertyDescriptor.builder()
		.name("publicMessage")
		.description("""
			Message describing why the operation failed. Null unless the operation failed.
			""")
		.type(nullable(String.class))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.from(EngineMutationProgressChangeDescriptor.THIS)
		.name("EngineMutationProgressStatus")
		.description("""
			Current status of an engine operation (e.g. activation or renaming of a catalog): running with its
			percentage, finished successfully (`finished`), or failed (`failed`, with the error code and message).
			The outcome of a finished operation is retained only for a limited time.
			""")
		.staticProperty(FAILED)
		.staticProperty(ERROR_CODE)
		.staticProperty(PUBLIC_MESSAGE)
		.build();
}
